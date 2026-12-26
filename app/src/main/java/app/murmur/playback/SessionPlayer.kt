package app.murmur.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.murmur.data.HeadsetSkip
import app.murmur.data.Settings
import com.google.common.util.concurrent.ListenableFuture

/**
 * The player that headsets, the notification and the app all talk to. It applies the listener's own skip lengths, and
 * lets a headset's next and previous buttons skip in time. The app itself changes episodes with
 * `seekToNextMediaItem`, which is a separate command and always changes the episode.
 */
@OptIn(UnstableApi::class)
class SessionPlayer(player: Player, private val settings: Settings) : ForwardingSimpleBasePlayer(player) {
    private val forwardMs get() = settings.skipForwardSec.value * 1000L
    private val backMs get() = settings.skipBackSec.value * 1000L

    override fun getState(): State {
        val state = super.getState()
        val commands = state.availableCommands.buildUpon().remove(Player.COMMAND_SET_SHUFFLE_MODE)
        if (settings.headsetSkip.value == HeadsetSkip.TIME && player.mediaItemCount > 0) {
            commands.add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_PREVIOUS)
        }
        return state.buildUpon().setAvailableCommands(commands.build())
            .setSeekForwardIncrementMs(forwardMs).setSeekBackIncrementMs(backMs).build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val inTime = settings.headsetSkip.value == HeadsetSkip.TIME
        return when {
            seekCommand == Player.COMMAND_SEEK_FORWARD || (inTime && seekCommand == Player.COMMAND_SEEK_TO_NEXT) -> skip(forwardMs)
            seekCommand == Player.COMMAND_SEEK_BACK || (inTime && seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS) -> skip(-backMs)
            else -> super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
    }

    private fun skip(byMs: Long): ListenableFuture<*> {
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        val target = (player.currentPosition + byMs).coerceIn(0, duration)
        return super.handleSeek(player.currentMediaItemIndex, target, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
    }

    fun settingsChanged() = invalidateState()
}
