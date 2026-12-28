package app.murmur.playback

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver
import app.murmur.MurmurApp

/**
 * Android delivers a headset's play button here when the app isn't running any more. There is no time limit on that: it
 * works for as long as Murmur was the last app to play audio.
 */
@OptIn(UnstableApi::class)
class ResumeReceiver : MediaButtonReceiver() {
    /** Android crashes an app that is started this way and then has nothing to play. */
    override fun shouldStartForegroundService(context: Context, intent: Intent): Boolean {
        val start = (context.applicationContext as MurmurApp).settings.currentEpisode.value > 0
        PlaybackLog.add("Headset button while the player was gone. Starting it: $start")
        return start
    }

    @RequiresApi(31)
    override fun onForegroundServiceStartNotAllowedException(
        context: Context, intent: Intent, e: ForegroundServiceStartNotAllowedException,
    ) = PlaybackLog.add("Android didn't allow starting from the background: ${e.message}")
}
