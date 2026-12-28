package app.murmur.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Sees to it that pressing play leads to sound. In the morning a phone often has no working connection for a while, and
 * a player that is waiting for one looks the same as a player that does nothing. So loading starts afresh as soon as the
 * network is back, goes on after the player has given up, and pressing play again tries again.
 */
@OptIn(UnstableApi::class)
class KeepGoing(context: Context, private val player: ExoPlayer, private val scope: CoroutineScope) : Player.Listener {
    private val network = context.getSystemService(ConnectivityManager::class.java)
    private var waitingSince = 0L
    private var failingSince = 0L
    private var pressedAt = 0L
    private var startedAt = 0L
    private var retry: Job? = null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = back("Network available")
        override fun onLost(network: Network) = PlaybackLog.add("Network lost")

        /** Android keeps apps off the network while the phone sleeps. */
        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) =
            if (blocked) PlaybackLog.add("Network blocked for the app") else back("Network open to the app")
    }

    fun start() {
        player.addListener(this)
        network.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
    }

    fun stop() {
        network.unregisterNetworkCallback(callback)
        retry?.cancel()
    }

    private fun waitedMs() = if (waitingSince == 0L) 0 else SystemClock.elapsedRealtime() - waitingSince

    private fun back(what: String) {
        PlaybackLog.add(what)
        // Android says it in several ways at once.
        if (startedAt > 0 && SystemClock.elapsedRealtime() - startedAt < 1_500) return
        if (player.playWhenReady && (player.playerError != null || waitedMs() > 1_500)) again("the network is back")
    }

    /**
     * The listener asks for sound although the player is already trying. Says whether that was taken as "try again". If
     * it wasn't, they pressed a second time, or the player has only just begun, and pausing is what they mean.
     */
    fun pressed(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (!player.playWhenReady || (player.playerError == null && waitedMs() < STUCK_MS) || now - pressedAt < SECOND_PRESS_MS) return false
        pressedAt = now
        again("play was pressed")
        return true
    }

    private fun again(why: String) {
        startedAt = SystemClock.elapsedRealtime()
        PlaybackLog.add("Trying afresh, because $why. Waited ${waitedMs()} ms at ${player.currentPosition}")
        // Also drops a connection that died without anyone noticing.
        player.stop()
        player.prepare()
        player.play()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val waiting = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
        if (!waiting) waitingSince = 0 else if (waitingSince == 0L) waitingSince = SystemClock.elapsedRealtime()
        if (player.isPlaying || !player.playWhenReady) {
            failingSince = 0
            retry?.cancel()
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        if (!temporary(error)) return
        val now = SystemClock.elapsedRealtime()
        if (failingSince == 0L) failingSince = now
        if (now - failingSince > GIVE_UP_MS) return
        retry?.cancel()
        retry = scope.launch {
            delay(5_000)
            if (player.playWhenReady && player.playerError != null) again("the connection failed")
        }
    }

    companion object {
        /** From when on waiting for data looks like nothing is happening. */
        const val STUCK_MS = 4_000L
        private const val SECOND_PRESS_MS = 5_000L

        /** Nobody wants a podcast to start by itself long after they gave up on it. */
        private const val GIVE_UP_MS = 10 * 60_000L

        fun temporary(error: PlaybackException) = error.errorCode in listOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
    }
}
