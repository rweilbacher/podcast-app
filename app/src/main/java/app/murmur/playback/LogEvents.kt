package app.murmur.playback

import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.IOException

/** Writes what the player goes through into the [PlaybackLog]. */
@OptIn(UnstableApi::class)
object LogEvents : AnalyticsListener {
    private fun state(state: Int) = when (state) {
        Player.STATE_IDLE -> "idle"
        Player.STATE_BUFFERING -> "waiting for data"
        Player.STATE_READY -> "ready"
        else -> "ended"
    }

    fun describe(player: Player) = "player ${state(player.playbackState)}, wants to play ${player.playWhenReady}, " +
        "episode ${player.currentMediaItem?.mediaId ?: "none"} at ${player.currentPosition}, loaded to ${player.bufferedPosition}"

    override fun onPlaybackStateChanged(eventTime: EventTime, state: Int) =
        PlaybackLog.add("Player ${state(state)} at ${eventTime.currentPlaybackPositionMs}")

    override fun onIsPlayingChanged(eventTime: EventTime, isPlaying: Boolean) =
        PlaybackLog.add(if (isPlaying) "Playing at ${eventTime.currentPlaybackPositionMs}" else "Silent at ${eventTime.currentPlaybackPositionMs}")

    override fun onPlayWhenReadyChanged(eventTime: EventTime, playWhenReady: Boolean, reason: Int) = PlaybackLog.add(
        (if (playWhenReady) "Play" else "Pause") + ", because " + when (reason) {
            Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "it was asked for"
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "another app took the sound"
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "the headset went away"
            Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "the episode ended"
            else -> "of reason $reason"
        },
    )

    override fun onPlaybackSuppressionReasonChanged(eventTime: EventTime, reason: Int) =
        PlaybackLog.add(if (reason == 0) "Sound is ours again" else "Held back, reason $reason")

    override fun onPlayerError(eventTime: EventTime, error: PlaybackException) =
        PlaybackLog.add("Gave up: ${error.errorCodeName}, ${causes(error)}")

    override fun onLoadError(eventTime: EventTime, info: LoadEventInfo, data: MediaLoadData, error: IOException, wasCanceled: Boolean) {
        if (!wasCanceled) PlaybackLog.add("Loading from ${info.uri.host} failed: ${causes(error)}")
    }

    override fun onAudioSinkError(eventTime: EventTime, error: Exception) = PlaybackLog.add("Sound output failed: ${causes(error)}")

    private fun causes(error: Throwable) = generateSequence(error) { it.cause }.take(4)
        .joinToString(" < ") { "${it.javaClass.simpleName} ${it.message.orEmpty().take(120)}" }
}
