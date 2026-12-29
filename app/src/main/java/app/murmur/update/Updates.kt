package app.murmur.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.murmur.BuildInfo
import app.murmur.playback.PlaybackLog
import app.murmur.playback.PlaybackService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A published version. [sha256] is null if GitHub doesn't state it. */
data class Release(val version: String, val url: String, val size: Long, val sha256: String?)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Newest : UpdateState
    data class Downloading(val version: String, val progress: Float) : UpdateState
    /** Downloaded, but the listener hasn't allowed the app to install anything yet. */
    data class NotAllowed(val version: String) : UpdateState
    data class Installing(val version: String) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** Gets new versions of the app from its releases on GitHub. Android only installs one that is signed with the same key. */
class Updates(
    private val context: Context, private val http: OkHttpClient, private val current: String = BuildInfo.VERSION,
    private val address: String = LATEST,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val turn = Mutex()
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val live = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = live.asStateFlow()

    /** Set while the app is on screen. Only then can it show Android's question whether to install. */
    @Volatile var visible = false

    /** Whether the listener pressed the button for the version that is being installed. */
    var asked: Boolean
        get() = prefs.getBoolean("asked", false)
        private set(new) = prefs.edit().putBoolean("asked", new).apply()

    fun allowed() = context.packageManager.canRequestPackageInstalls()

    /** Where the listener allows this app to install updates. */
    fun permissionPage() = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /** The update button. */
    fun now() {
        if (turn.isLocked) return
        scope.launch {
            turn.withLock {
                try {
                    live.value = UpdateState.Checking
                    val release = newer()
                    if (release == null) {
                        live.value = UpdateState.Newest
                        return@withLock
                    }
                    val file = download(release)
                    if (allowed()) install(release, file, asked = true) else live.value = UpdateState.NotAllowed(release.version)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PlaybackLog.add("Update failed: $e")
                    live.value = UpdateState.Failed(
                        if (e is UpdateException) "${e.message}." else "Couldn't get the update. Check your connection.",
                    )
                }
            }
        }
    }

    enum class Night { DONE, BUSY, NOT_ALLOWED }

    /** The nightly check. Installs only while nobody is using the app. */
    suspend fun nightly(): Pair<Night, Release?> = turn.withLock {
        try {
            val release = newer() ?: return Night.DONE to null
            val file = download(release)
            when {
                !allowed() -> Night.NOT_ALLOWED to release
                inUse() -> Night.BUSY to release
                else -> {
                    install(release, file, asked = false)
                    Night.DONE to release
                }
            }
        } finally {
            if (live.value !is UpdateState.Installing) live.value = UpdateState.Idle
        }
    }

    /** Whoever paused a moment ago is likely to go on. */
    private fun inUse() = visible || PlaybackService.active || System.currentTimeMillis() - PlaybackService.lastActive < QUIET_MS

    /** The newest release, if it is newer than this app. */
    suspend fun newer(): Release? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(address).header("Accept", "application/vnd.github+json").build()
        val release = http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw UpdateException("GitHub didn't answer as expected (${response.code})")
            parse(response.body.string())
        }
        if (isNewer(release.version, current)) release else null.also { dir().deleteRecursively() }
    }

    private fun dir() = File(context.cacheDir, "update")

    /** Keeps a complete file, so that waiting for a quiet moment doesn't download it again. */
    suspend fun download(release: Release): File = withContext(Dispatchers.IO) {
        val target = File(dir(), "${release.version}.apk")
        if (target.exists() && fits(target, release)) return@withContext target
        dir().deleteRecursively()
        dir().mkdirs()
        live.value = UpdateState.Downloading(release.version, 0f)
        val part = File(dir(), "part")
        http.newCall(Request.Builder().url(release.url).build()).execute().use { response ->
            if (!response.isSuccessful) throw UpdateException("GitHub didn't answer as expected (${response.code})")
            val source = response.body.byteStream()
            part.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = source.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    done += read
                    if (release.size > 0) live.value = UpdateState.Downloading(release.version, (done.toFloat() / release.size).coerceAtMost(1f))
                }
            }
        }
        if (!fits(part, release) || !part.renameTo(target)) {
            part.delete()
            throw UpdateException("The download was damaged. Try again")
        }
        target
    }

    private fun fits(file: File, release: Release) =
        file.length() == release.size && (release.sha256 == null || release.sha256.equals(sha256(file), ignoreCase = true))

    /** Android closes the app while it replaces it. What happens until then arrives at [UpdateReceiver]. */
    private suspend fun install(release: Release, file: File, asked: Boolean) {
        live.value = UpdateState.Installing(release.version)
        this.asked = asked
        PlaybackLog.add("Installing version ${release.version}, asked for $asked")
        withContext(Dispatchers.IO) {
            val installer = context.packageManager.packageInstaller
            // What an earlier try left behind.
            for (old in installer.mySessions) runCatching { installer.abandonSession(old.sessionId) }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(file.length())
                // Android still asks when it sees a reason to.
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("app", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val answer = PendingIntent.getBroadcast(
                    context, id, Intent(context, UpdateReceiver::class.java).putExtra(UpdateReceiver.VERSION, release.version),
                    // Android adds its answer to the intent.
                    PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
                )
                session.commit(answer.intentSender)
            }
        }
    }

    /** The installation ended without a new version. */
    fun stopped(message: String?) {
        live.value = if (message == null) UpdateState.Idle else UpdateState.Failed(message)
    }

    fun finished() {
        asked = false
        dir().deleteRecursively()
    }

    class UpdateException(message: String) : IOException(message)

    companion object {
        private const val LATEST = "https://api.github.com/repos/rweilbacher/podcast-app/releases/latest"
        private const val QUIET_MS = 10 * 60_000L

        fun parse(json: String): Release = try {
            val release = JSONObject(json)
            val assets = release.getJSONArray("assets")
            val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") }
                ?: throw UpdateException("The newest version has no file to install")
            Release(
                release.getString("tag_name").removePrefix("v"), apk.getString("browser_download_url"), apk.getLong("size"),
                apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
            )
        } catch (e: JSONException) {
            throw UpdateException("GitHub didn't answer as expected")
        }

        /** Compares by number, so 0.10 is newer than 0.9. */
        fun isNewer(version: String, than: String): Boolean {
            val (a, b) = listOf(version, than).map { it.split('.').map { part -> part.toIntOrNull() ?: 0 } }
            for (i in 0 until maxOf(a.size, b.size)) {
                val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (difference != 0) return difference > 0
            }
            return false
        }

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { source ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
