package app.murmur.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.murmur.MainActivity
import app.murmur.MurmurApp
import app.murmur.R
import app.murmur.data.DownloadState
import app.murmur.data.Repository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

object Downloads {
    private val live = MutableStateFlow<Map<Long, Float>>(emptyMap())

    /** Progress from 0 to 1 of the downloads that are running, by episode id. */
    val progress: StateFlow<Map<Long, Float>> = live.asStateFlow()

    internal fun report(id: Long, value: Float?) = live.update { if (value == null) it - id else it + (id to value) }

    fun dir(context: Context) = File(context.getExternalFilesDir(null) ?: context.filesDir, "episodes").apply { mkdirs() }

    private fun workName(id: Long) = "download-$id"

    suspend fun enqueue(context: Context, repo: Repository, id: Long, wifiOnly: Boolean) {
        repo.db.episodes().setDownloadState(id, DownloadState.QUEUED)
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.EPISODE to id))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build(),
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(id), ExistingWorkPolicy.REPLACE, request)
    }

    /** Cancels a running download or removes a finished one. */
    suspend fun delete(context: Context, repo: Repository, id: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        val episode = repo.db.episodes().get(id) ?: return
        if (episode.downloadState == DownloadState.NONE) return
        repo.db.episodes().clearDownload(id)
        withContext(Dispatchers.IO) {
            episode.filePath?.let { File(it).delete() }
            File(dir(context), "$id.part").delete()
        }
    }

    fun scheduleRefresh(context: Context) {
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(4, TimeUnit.HOURS)
            .setInitialDelay(4, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("refresh", ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as MurmurApp).repo.refreshAll()
        return Result.success()
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = applicationContext as MurmurApp
    private val id = params.inputData.getLong(EPISODE, 0)

    override suspend fun doWork(): Result {
        val episodes = app.repo.db.episodes()
        val episode = episodes.get(id) ?: return Result.success()
        if (episode.downloadState == DownloadState.DONE) return Result.success()
        // Android refuses this for downloads that start in the background. They still run, within the usual time limit.
        runCatching { setForeground(info(episode.title)) }
        return slots.withPermit {
            try {
                episodes.setDownloadState(id, DownloadState.DOWNLOADING)
                val file = withContext(Dispatchers.IO) { fetch(episode.audioUrl) }
                episodes.setDownloaded(id, file.path, file.length())
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is IOException && e !is RefusedException && runAttemptCount < 4) {
                    episodes.setDownloadState(id, DownloadState.QUEUED)
                    Result.retry()
                } else {
                    episodes.setDownloadState(id, DownloadState.FAILED)
                    Result.failure()
                }
            } finally {
                Downloads.report(id, null)
            }
        }
    }

    private class RefusedException(code: Int) : IOException("HTTP $code")

    private suspend fun fetch(url: String): File {
        val dir = Downloads.dir(applicationContext)
        val part = File(dir, "$id.part")
        val have = part.length()
        val request = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        app.http.newCall(request).execute().use { response ->
            if (response.code == 416) {
                part.delete()
                throw IOException("Partial file no longer matches")
            }
            if (response.code in 400..499 && response.code != 408 && response.code != 429) throw RefusedException(response.code)
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val append = response.code == 206
            val body = response.body
            val total = body.contentLength().let { if (it < 0) -1 else it + if (append) have else 0 }
            var done = if (append) have else 0
            var reported = -1f
            FileOutputStream(part, append).use { out ->
                val source = body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = source.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    done += read
                    val now = if (total > 0) done.toFloat() / total else 0f
                    if (now - reported >= 0.01f) {
                        Downloads.report(id, now)
                        reported = now
                    }
                }
            }
            if (total > 0 && done < total) throw IOException("Connection closed early")
        }
        val name = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "mp3")
        val target = File(dir, "$id.${name.filter(Char::isLetterOrDigit).take(4).ifEmpty { "mp3" }}")
        target.delete()
        if (!part.renameTo(target)) throw IOException("Couldn't save the file")
        return target
    }

    override suspend fun getForegroundInfo() = info("Episode")

    private fun info(title: String): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            applicationContext, 0, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle("Downloading").setContentText(title)
            .setProgress(0, 0, true).setOngoing(true).setSilent(true).setContentIntent(open).build()
        return ForegroundInfo(id.hashCode() + 5000, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val EPISODE = "episode"
        private const val CHANNEL = "downloads"
        private val slots = Semaphore(3)
    }
}
