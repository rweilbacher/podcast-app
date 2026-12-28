package app.murmur.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.murmur.BuildInfo
import app.murmur.MainActivity
import app.murmur.MurmurApp
import app.murmur.R
import app.murmur.playback.PlaybackLog
import java.io.IOException
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Looks for a new version around four in the morning, or as soon after that as the phone has time and a connection. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as MurmurApp
        if (!app.settings.nightlyUpdates.value) return Result.success()
        // If tonight doesn't work out, there's tomorrow night.
        val later = if (runAttemptCount < TRIES) Result.retry() else Result.success()
        val (night, release) = try {
            app.updates.nightly()
        } catch (e: IOException) {
            PlaybackLog.add("Nightly update failed: $e")
            return later
        }
        PlaybackLog.add("Nightly update: $night, new version ${release?.version ?: "none"}")
        return when (night) {
            Updates.Night.DONE -> Result.success()
            Updates.Night.BUSY -> later
            Updates.Night.NOT_ALLOWED -> {
                UpdateNotice.ready(app, release!!.version)
                Result.success()
            }
        }
    }

    companion object {
        private const val TRIES = 8

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(untilFour(ZonedDateTime.now()).toMinutes(), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 20, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("update", ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun untilFour(now: ZonedDateTime): Duration {
            val today = now.with(LocalTime.of(4, 0))
            return Duration.between(now, if (today.isAfter(now)) today else today.plusDays(1))
        }
    }
}

/** Android's answers while it installs a new version, and the first sign of life of that version. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as MurmurApp
        val updates = app.updates
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            PlaybackLog.add("Updated to version ${BuildInfo.VERSION}")
            // After the button the app has closed under the listener's finger. At night nobody needs to know.
            if (updates.asked) UpdateNotice.done(app) else UpdateNotice.clear(app)
            updates.finished()
            return
        }
        val version = intent.getStringExtra(VERSION).orEmpty()
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        PlaybackLog.add("Update to $version: status $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}")
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {}
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (updates.visible && question != null) {
                    context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    updates.stopped(null)
                    UpdateNotice.ready(app, version)
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                updates.stopped(null)
                if (!updates.asked) UpdateNotice.ready(app, version)
            }
            else -> {
                updates.stopped(
                    if (status == PackageInstaller.STATUS_FAILURE_STORAGE) "There isn't enough free space for the update."
                    else "Android didn't install the update.",
                )
                if (!updates.asked) UpdateNotice.ready(app, version)
            }
        }
    }

    companion object {
        const val VERSION = "version"
    }
}

private object UpdateNotice {
    private const val CHANNEL = "updates"
    private const val ID = 4000

    /** Pressing it does the same as the button in the settings. */
    fun ready(context: Context, version: String) =
        show(context, "Version $version is ready", "Tap to install it", Intent(context, MainActivity::class.java).putExtra(MainActivity.UPDATE, true))

    fun done(context: Context) =
        show(context, "Updated to version ${BuildInfo.VERSION}", "Tap to open the app", Intent(context, MainActivity::class.java))

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)

    private fun show(context: Context, title: String, text: String, open: Intent) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_LOW))
        manager.notify(
            ID,
            NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(context, 2, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                ).build(),
        )
    }
}
