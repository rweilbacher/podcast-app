package app.murmur.playback

import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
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
    override fun shouldStartForegroundService(context: Context, intent: Intent): Boolean =
        (context.applicationContext as MurmurApp).settings.currentEpisode.value > 0
}
