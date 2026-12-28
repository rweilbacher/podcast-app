package app.murmur.playback

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.content.FileProvider
import app.murmur.BuildInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * What the player did and why, kept on the phone only. "I pressed play and nothing happened" can't be explained the next
 * morning without it. The listener can share it from the settings.
 */
object PlaybackLog {
    private const val LIMIT = 300_000L
    private val writer = Executors.newSingleThreadExecutor()
    private var dir: File? = null

    /** Also notes how the app ended last time, which it can't do itself when Android stops it. */
    fun start(app: Application) {
        dir = File(app.filesDir, "log").apply { mkdirs() }
        add("App started, version ${BuildInfo.VERSION}, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}")
        writer.execute {
            runCatching {
                val manager = app.getSystemService(ActivityManager::class.java)
                val power = app.getSystemService(PowerManager::class.java)
                write(
                    System.currentTimeMillis(),
                    "Battery unlimited ${power.isIgnoringBatteryOptimizations(app.packageName)}, saver ${power.isPowerSaveMode}, " +
                        "phone asleep ${power.isDeviceIdleMode}" +
                        if (Build.VERSION.SDK_INT >= 28) ", background restricted ${manager.isBackgroundRestricted}" else "",
                )
                if (Build.VERSION.SDK_INT >= 30) manager.getHistoricalProcessExitReasons(app.packageName, 0, 1).firstOrNull()?.let {
                    write(System.currentTimeMillis(), "Last ended ${time(it.timestamp)}, reason ${it.reason} ${it.description.orEmpty()}")
                }
            }
        }
    }

    fun add(line: String) {
        val now = System.currentTimeMillis()
        writer.execute { runCatching { write(now, line) } }
    }

    private fun time(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(ms))

    private fun write(at: Long, line: String) {
        val dir = dir ?: return
        val file = File(dir, "log.txt")
        if (file.length() > LIMIT) file.renameTo(File(dir, "older.txt"))
        file.appendText("${time(at)}  $line\n")
    }

    /** Hands the log to whichever app the listener picks. */
    fun share(context: Context) {
        val dir = dir ?: return
        writer.submit {
            File(dir, "playback-log.txt").writeText(
                listOf("older.txt", "log.txt").map { File(dir, it) }.filter { it.exists() }.joinToString("") { it.readText() },
            )
        }.get()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", File(dir, "playback-log.txt"))
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, null))
    }
}
