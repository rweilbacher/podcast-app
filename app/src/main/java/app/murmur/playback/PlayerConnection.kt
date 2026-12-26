package app.murmur.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.murmur.data.EpisodeRow
import app.murmur.data.Repository
import app.murmur.data.Settings
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PlayerState(
    /** The episode loaded in the player, or 0 while the player is empty. */
    val episodeId: Long = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val error: String? = null,
)

/** The screen's link to the playback service. Connected only while the app is visible. */
class PlayerConnection(
    private val context: Context, private val scope: CoroutineScope, private val repo: Repository,
    private val settings: Settings,
) {
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val mutable = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = mutable.asStateFlow()

    fun connect() {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val pending = MediaController.Builder(context, token).buildAsync()
        future = pending
        pending.addListener({
            if (future !== pending || pending.isCancelled) return@addListener
            controller = runCatching { pending.get() }.getOrNull()?.also { it.addListener(listener) }
            publish()
        }, ContextCompat.getMainExecutor(context))
        scope.launch {
            while (future === pending) {
                if (controller?.isPlaying == true) publish()
                delay(500)
            }
        }
    }

    fun disconnect() {
        future?.let(MediaController::releaseFuture)
        future = null
        controller = null
    }

    /** Plays [episodeId] and makes [shown], the list it was picked from, the playing list. */
    fun play(episodeId: Long, shown: List<EpisodeRow>, source: String) {
        if (state.value.episodeId == episodeId) {
            toggle()
            return
        }
        scope.launch {
            repo.setQueue(shown, episodeId, source)
            load(episodeId)
        }
    }

    /** Jumps to an episode that is already in the playing list. */
    fun jumpTo(episodeId: Long) = load(episodeId)

    private fun load(episodeId: Long) {
        controller?.sendCustomCommand(PlaybackService.LOAD, Bundle().apply { putLong(PlaybackService.EPISODE, episodeId) })
    }

    fun toggle() {
        val c = controller ?: return
        when {
            c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING) -> c.pause()
            // With nothing loaded, the service restores the last episode.
            c.mediaItemCount == 0 -> if (settings.currentEpisode.value > 0) c.play()
            else -> {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
                c.play()
            }
        }
    }

    fun skipBack() = controller?.seekBack() ?: Unit
    fun skipForward() = controller?.seekForward() ?: Unit
    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
        publish()
    }
    fun nextEpisode() = controller?.seekToNextMediaItem() ?: Unit

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish()
    }

    private fun publish() {
        val c = controller ?: return
        mutable.value = PlayerState(
            episodeId = c.currentMediaItem?.mediaId?.toLongOrNull() ?: 0,
            playing = c.isPlaying,
            buffering = c.playWhenReady && c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition,
            durationMs = c.duration.takeIf { it != C.TIME_UNSET } ?: 0,
            error = c.playerError?.let { "Couldn't play this episode. Check your connection and press play to try again." },
        )
    }
}
