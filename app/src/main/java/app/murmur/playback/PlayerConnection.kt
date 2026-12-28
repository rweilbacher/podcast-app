package app.murmur.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.murmur.data.Direction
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
    /** A tap is waiting for the service. */
    val starting: Boolean = false,
)

/**
 * The screen's link to the playback service. Connected only while the app is visible. Connecting takes a moment, longer
 * when Android has stopped the service meanwhile, so what the listener taps until then is kept and carried out.
 */
class PlayerConnection(
    private val context: Context, private val scope: CoroutineScope, private val repo: Repository,
    private val settings: Settings,
) {
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var visible = false

    /** Since when the player has been waiting for data, as far as seen from here. 0 is "since before the app was opened". */
    private var waitingSince = 0L
    private var waiting = ArrayList<(MediaController) -> Unit>()
    private val mutable = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = mutable.asStateFlow()

    fun connect() {
        visible = true
        if (future == null) open()
    }

    private fun open() {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val pending = MediaController.Builder(context, token).setListener(object : MediaController.Listener {
            override fun onDisconnected(controller: MediaController) {
                if (this@PlayerConnection.controller !== controller) return
                close()
                if (visible) open()
            }
        }).buildAsync()
        future = pending
        pending.addListener({
            if (future !== pending || pending.isCancelled) return@addListener
            val connected = runCatching { pending.get() }.getOrNull()
            if (connected == null) {
                // The next tap tries again.
                future = null
                waiting.clear()
                mutable.value = mutable.value.copy(starting = false)
                return@addListener
            }
            controller = connected
            waitingSince = 0
            mutable.value = mutable.value.copy(buffering = true)
            connected.addListener(listener)
            val actions = waiting
            waiting = ArrayList()
            actions.forEach { it(connected) }
            publish()
            if (!visible) closeSoon()
        }, ContextCompat.getMainExecutor(context))
        scope.launch {
            while (future === pending) {
                if (controller?.isPlaying == true) publish()
                delay(500)
            }
        }
    }

    fun disconnect() {
        visible = false
        // Someone who taps play and pockets the phone at once still wants to hear something.
        if (waiting.isEmpty()) close()
    }

    /** Leaves the service time to start playing, which then keeps it alive. */
    private fun closeSoon() = scope.launch {
        delay(5_000)
        if (!visible) close()
    }

    private fun close() {
        future?.let(MediaController::releaseFuture)
        future = null
        controller = null
        // What the player does unseen isn't known, so the next connection starts from nothing.
        mutable.value = mutable.value.copy(buffering = false)
    }

    private fun withPlayer(action: (MediaController) -> Unit) {
        val connected = controller?.takeIf { it.isConnected }
        if (connected != null) return action(connected)
        waiting += action
        mutable.value = mutable.value.copy(starting = true)
        if (controller != null) close()
        if (future == null) open()
    }

    /** Plays [episodeId] and makes [shown], the list it was picked from, the playing list. */
    fun play(episodeId: Long, shown: List<EpisodeRow>, source: String, direction: Direction = Direction.DOWN) {
        val loaded = state.value.episodeId == episodeId
        if (loaded && (state.value.playing || settings.queueSource.value == source)) {
            toggle()
            return
        }
        scope.launch {
            repo.setQueue(shown, episodeId, source, direction)
            if (loaded) toggle() else load(episodeId)
        }
    }

    /** Jumps to an episode that is already in the playing list. */
    fun jumpTo(episodeId: Long) = load(episodeId)

    /** Goes to a neighbouring episode, which the playing list may have left out. */
    fun stepTo(episodeId: Long) {
        scope.launch {
            repo.ensureQueued(episodeId)
            load(episodeId)
        }
    }

    private fun load(episodeId: Long) = withPlayer {
        it.sendCustomCommand(PlaybackService.LOAD, Bundle().apply { putLong(PlaybackService.EPISODE, episodeId) })
    }

    fun toggle() {
        val c = controller?.takeIf { it.isConnected }
        when {
            // The button shows play until the connection is there, and a second tap means the same as the first.
            c == null -> if (!state.value.starting) withPlayer(::start)
            c.isPlaying -> c.pause()
            // Nothing is to be heard, so a tap means play. Only one right after the start, or a second one, means stop.
            c.playWhenReady && c.playbackState == Player.STATE_BUFFERING ->
                if (SystemClock.elapsedRealtime() - waitingSince < KeepGoing.STUCK_MS) c.pause()
                else c.sendCustomCommand(PlaybackService.AGAIN, Bundle.EMPTY)
            else -> start(c)
        }
    }

    private fun start(c: MediaController) {
        if (c.isPlaying) return
        if (c.mediaItemCount == 0) {
            // With nothing loaded, the service restores the last episode.
            if (settings.currentEpisode.value > 0) c.play()
            return
        }
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
        // Another app took the sound and never gave it back. Only a fresh start asks for it again.
        if (c.playWhenReady && c.playbackState == Player.STATE_READY) c.pause()
        c.play()
    }

    fun pause() {
        controller?.takeIf { it.isConnected }?.pause()
    }

    fun skipBack() = withPlayer { it.seekBack() }
    fun skipForward() = withPlayer { it.seekForward() }
    fun seekTo(positionMs: Long) = withPlayer {
        it.seekTo(positionMs)
        publish()
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish()
    }

    private fun publish() {
        val c = controller ?: return
        val waiting = c.playWhenReady && c.playbackState == Player.STATE_BUFFERING
        if (waiting && !mutable.value.buffering && mutable.value.episodeId != 0L) waitingSince = SystemClock.elapsedRealtime()
        mutable.value = PlayerState(
            episodeId = c.currentMediaItem?.mediaId?.toLongOrNull() ?: 0,
            playing = c.isPlaying,
            buffering = waiting,
            positionMs = c.currentPosition,
            durationMs = c.duration.takeIf { it != C.TIME_UNSET } ?: 0,
            error = c.playerError?.let {
                if (c.playWhenReady && KeepGoing.temporary(it)) "No connection. It goes on as soon as there is one."
                else "Couldn't play this episode. Check your connection and press play to try again."
            },
        )
    }
}
