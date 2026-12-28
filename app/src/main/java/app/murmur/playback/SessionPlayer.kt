package app.murmur.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.murmur.data.EpisodeRow
import app.murmur.data.HeadsetSkip
import app.murmur.data.Neighbours
import app.murmur.data.Settings
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * The player that headsets, the notification and the app all talk to. It applies the listener's own skip lengths, and
 * lets a headset's next and previous buttons skip in time. The notification's buttons use `seekToNextMediaItem`, which
 * is a separate command and always changes the episode. Which one that is, [neighbours] says and not the playing list,
 * because the list's direction is only about what plays by itself.
 */
@OptIn(UnstableApi::class)
class SessionPlayer(player: Player, private val settings: Settings, private val step: (Long) -> Unit) : ForwardingSimpleBasePlayer(player) {
    var neighbours = Neighbours()
        set(value) {
            field = value
            invalidateState()
        }
    private val forwardMs get() = settings.skipForwardSec.value * 1000L
    private val backMs get() = settings.skipBackSec.value * 1000L

    override fun getState(): State {
        val state = super.getState()
        val commands = state.availableCommands.buildUpon().remove(Player.COMMAND_SET_SHUFFLE_MODE)
        val loaded = player.mediaItemCount > 0
        val inTime = settings.headsetSkip.value == HeadsetSkip.TIME
        fun offer(command: Int, available: Boolean) {
            if (available) commands.add(command) else commands.remove(command)
        }
        offer(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, loaded && neighbours.next != null)
        offer(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, loaded && neighbours.previous != null)
        offer(Player.COMMAND_SEEK_TO_NEXT, loaded && (inTime || neighbours.next != null))
        offer(Player.COMMAND_SEEK_TO_PREVIOUS, loaded)
        return state.buildUpon().setAvailableCommands(commands.build())
            .setSeekForwardIncrementMs(forwardMs).setSeekBackIncrementMs(backMs).build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val inTime = settings.headsetSkip.value == HeadsetSkip.TIME
        return when {
            seekCommand == Player.COMMAND_SEEK_FORWARD || (inTime && seekCommand == Player.COMMAND_SEEK_TO_NEXT) -> skip(forwardMs)
            seekCommand == Player.COMMAND_SEEK_BACK || (inTime && seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS) -> skip(-backMs)
            seekCommand == Player.COMMAND_SEEK_TO_NEXT || seekCommand == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> go(neighbours.next)
            seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> go(neighbours.previous)
            // Further into an episode, a headset's previous button first goes back to its start.
            seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS ->
                if (neighbours.previous != null && player.currentPosition <= player.maxSeekToPreviousPosition) go(neighbours.previous)
                else super.handleSeek(player.currentMediaItemIndex, 0, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
            else -> super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
    }

    private fun go(episode: EpisodeRow?): ListenableFuture<*> {
        episode?.let { step(it.id) }
        return Futures.immediateVoidFuture()
    }

    private fun skip(byMs: Long): ListenableFuture<*> {
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        val target = (player.currentPosition + byMs).coerceIn(0, duration)
        return super.handleSeek(player.currentMediaItemIndex, target, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
    }

    fun settingsChanged() = invalidateState()
}
