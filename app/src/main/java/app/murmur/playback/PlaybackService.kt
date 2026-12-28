package app.murmur.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import app.murmur.MainActivity
import app.murmur.MurmurApp
import app.murmur.R
import app.murmur.data.Direction
import app.murmur.data.EpisodeRow
import app.murmur.data.Queue
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val app get() = application as MurmurApp
    private val settings get() = app.settings
    private val repo get() = app.repo

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var exo: ExoPlayer
    private lateinit var player: SessionPlayer
    private lateinit var keepGoing: KeepGoing
    private var session: MediaLibrarySession? = null

    /** The playing list as stored. The database is the truth and the player follows it. */
    private var rows: Map<Long, EpisodeRow> = emptyMap()

    /** Listening state is written strictly in order, and the last write still lands when the service stops. */
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    override fun onCreate() {
        super.onCreate()
        PlaybackLog.add("Player created")
        exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(Streams.sources(this, app.http))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(60_000, 300_000, 1_000, 2_500).build())
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exo.addListener(listener)
        exo.addAnalyticsListener(LogEvents)
        keepGoing = KeepGoing(this, exo, scope).also { it.start() }
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() = PlaybackLog.add("Android didn't allow playing from the background")
        })
        player = SessionPlayer(exo, settings, ::step)

        session = MediaLibrarySession.Builder(this, player, callback)
            .setBitmapLoader(ArtworkLoader(this, scope))
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 1, Intent(this, MainActivity::class.java).putExtra(MainActivity.OPEN_PLAYER, true),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .setMediaButtonPreferences(buttons())
            .build()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) },
        )

        CoroutineScope(Dispatchers.IO).launch { for (write in writes) runCatching { write() } }
        scope.launch { repo.db.queue().observe().collect(::follow) }
        scope.launch { resume(play = false) }
        scope.launch { repo.neighbours.collect { player.neighbours = it } }
        scope.launch { settings.speed.flow.collect { exo.setPlaybackSpeed(it) } }
        scope.launch { settings.skipSilence.flow.collect { exo.skipSilenceEnabled = it } }
        scope.launch {
            settings.direction.flow.collect { direction ->
                val up = direction == Direction.UP
                exo.setShuffleOrder(
                    if (up) ReverseOrder(exo.mediaItemCount) else ShuffleOrder.UnshuffledShuffleOrder(exo.mediaItemCount),
                )
                exo.shuffleModeEnabled = up
            }
        }
        scope.launch {
            combine(settings.skipBackSec.flow, settings.skipForwardSec.flow, settings.headsetSkip.flow) { _, _, _ -> }
                .collect {
                    player.settingsChanged()
                    session?.setMediaButtonPreferences(buttons())
                }
        }
        scope.launch {
            combine(settings.continuous.flow, SleepTimer.state) { continuous, sleep -> !continuous || sleep == Sleep.EndOfEpisode }
                .collect { exo.pauseAtEndOfMediaItems = it }
        }
        scope.launch { SleepTimer.state.collectLatest(::sleep) }
        scope.launch {
            while (true) {
                delay(5_000)
                if (exo.isPlaying) savePosition()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        PlaybackLog.add("Player destroyed at ${exo.currentPosition}")
        active = false
        keepGoing.stop()
        savePosition()
        writes.close()
        SleepTimer.state.value = Sleep.Off
        session?.release()
        session = null
        player.release()
        scope.cancel()
        super.onDestroy()
    }

    private fun buttons(): List<CommandButton> {
        val back = settings.skipBackSec.value
        val forward = settings.skipForwardSec.value
        return listOf(
            CommandButton.Builder(
                when (back) {
                    5 -> CommandButton.ICON_SKIP_BACK_5
                    10 -> CommandButton.ICON_SKIP_BACK_10
                    15 -> CommandButton.ICON_SKIP_BACK_15
                    30 -> CommandButton.ICON_SKIP_BACK_30
                    else -> CommandButton.ICON_SKIP_BACK
                },
            ).setPlayerCommand(Player.COMMAND_SEEK_BACK).setDisplayName("Back $back seconds")
                .setSlots(CommandButton.SLOT_BACK).build(),
            CommandButton.Builder(
                when (forward) {
                    5 -> CommandButton.ICON_SKIP_FORWARD_5
                    10 -> CommandButton.ICON_SKIP_FORWARD_10
                    15 -> CommandButton.ICON_SKIP_FORWARD_15
                    30 -> CommandButton.ICON_SKIP_FORWARD_30
                    else -> CommandButton.ICON_SKIP_FORWARD
                },
            ).setPlayerCommand(Player.COMMAND_SEEK_FORWARD).setDisplayName("Forward $forward seconds")
                .setSlots(CommandButton.SLOT_FORWARD).build(),
            CommandButton.Builder(CommandButton.ICON_NEXT).setPlayerCommand(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .setDisplayName("Next episode").setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
                .build(),
            CommandButton.Builder(CommandButton.ICON_PREVIOUS).setPlayerCommand(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .setDisplayName("Previous episode").setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
                .build(),
        )
    }

    // ---- Playing list ----

    private fun MediaItem.episodeId() = mediaId.toLongOrNull() ?: 0L

    private fun EpisodeRow.uri(): Uri {
        val file = filePath?.let(::File)?.takeIf { it.exists() }
        return if (file != null) Uri.fromFile(file) else Uri.parse(audioUrl)
    }

    private fun EpisodeRow.toItem(): MediaItem = MediaItem.Builder()
        .setMediaId(id.toString())
        .setUri(uri())
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setArtist(podcastTitle).setAlbumTitle(podcastTitle)
                .setArtworkUri(artworkUrl?.let(Uri::parse)).setIsPlayable(true).setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE).build(),
        )
        .build()

    /** Where listening should pick up. An episode left in its last seconds starts over. */
    private fun EpisodeRow.startMs(): Long =
        if (played || (durationMs > 0 && positionMs > durationMs - 5_000)) 0 else positionMs

    /** The stored list and the point to start from, or null when there is nothing to play. */
    private suspend fun restore(episodeId: Long, resuming: Boolean): MediaSession.MediaItemsWithStartPosition? {
        val stored = repo.db.queue().rows()
        var index = stored.indexOfFirst { it.id == episodeId }
        val list = if (index >= 0) stored else listOfNotNull(repo.db.episodes().row(episodeId)).also { index = 0 }
        if (list.isEmpty()) return null
        // After finishing an episode, a headset press hours later should carry on, not repeat it.
        if (resuming && list[index].played) {
            Queue.nextIndex(list.size, index, settings.direction.value)?.let { index = it }
        }
        rows = list.associateBy { it.id }
        return MediaSession.MediaItemsWithStartPosition(list.map { it.toItem() }, index, list[index].startMs())
    }

    /**
     * Fills an empty player with the last episode. This happens as soon as the service starts, so that the player is
     * never empty when a button is pressed, also after Android has restarted the service by itself.
     */
    private suspend fun resume(play: Boolean) {
        if (exo.mediaItemCount == 0) {
            val start = restore(settings.currentEpisode.value, resuming = true) ?: return
            // Something else may have loaded an episode meanwhile.
            if (exo.mediaItemCount == 0) exo.setMediaItems(start.mediaItems, start.startIndex, start.startPositionMs)
        }
        if (play && !keepGoing.pressed()) {
            exo.prepare()
            exo.play()
        }
    }

    /** Goes to the previous or next episode, and stays paused if it was. */
    private fun step(episodeId: Long) {
        val index = (0 until exo.mediaItemCount).firstOrNull { exo.getMediaItemAt(it).episodeId() == episodeId }
        if (index != null) {
            exo.seekToDefaultPosition(index)
            return
        }
        val play = exo.playWhenReady
        scope.launch {
            repo.ensureQueued(episodeId)
            load(episodeId, play)
        }
    }

    private suspend fun load(episodeId: Long, play: Boolean = true) {
        savePosition()
        val start = restore(episodeId, resuming = false) ?: return
        exo.setMediaItems(start.mediaItems, start.startIndex, start.startPositionMs)
        exo.prepare()
        if (play) exo.play()
    }

    /** Applies edits to the stored list around the current episode, which keeps playing undisturbed. */
    private fun follow(stored: List<EpisodeRow>) {
        rows = stored.associateBy { it.id }
        val current = exo.currentMediaItem?.episodeId() ?: return
        val at = stored.indexOfFirst { it.id == current }
        if (at < 0) return
        val loaded = (0 until exo.mediaItemCount).map { exo.getMediaItemAt(it) }
        if (loaded.map { it.episodeId() } == stored.map { it.id }) {
            // Same episodes, but one may have been downloaded or deleted since.
            stored.forEachIndexed { index, row ->
                if (index != at && loaded[index].localConfiguration?.uri != row.uri()) exo.replaceMediaItem(index, row.toItem())
            }
            return
        }
        val here = exo.currentMediaItemIndex
        exo.removeMediaItems(here + 1, exo.mediaItemCount)
        exo.removeMediaItems(0, here)
        exo.addMediaItems(stored.drop(at + 1).map { it.toItem() })
        exo.addMediaItems(0, stored.take(at).map { it.toItem() })
    }

    // ---- Listening state ----

    private fun savePosition() {
        val id = exo.currentMediaItem?.episodeId() ?: return
        if (exo.playbackState == Player.STATE_ENDED) return
        // Loaded, but not listened to.
        if (exo.currentPosition == rows[id]?.positionMs) return
        savePosition(id, exo.currentPosition)
    }

    private fun savePosition(id: Long, positionMs: Long) {
        val now = System.currentTimeMillis()
        writes.trySend { repo.db.episodes().savePosition(id, positionMs, now) }
    }

    /** It stays on the list, so that the listener can go back to it. */
    private fun finished(id: Long) {
        writes.trySend { repo.setPlayed(id, true) }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            active = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.episodeId() ?: return
            settings.currentEpisode.value = id
            val row = rows[id]
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
                val start = row?.startMs() ?: 0
                if (start > 0) exo.seekTo(start)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val id = exo.currentMediaItem?.episodeId() ?: return
            if (isPlaying && rows[id]?.played == true) writes.trySend { repo.db.episodes().clearPlayed(id) }
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            val oldId = old.mediaItem?.episodeId() ?: return
            if (oldId == new.mediaItem?.episodeId()) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) savePosition(oldId, new.positionMs)
                return
            }
            when (reason) {
                Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> finished(oldId)
                Player.DISCONTINUITY_REASON_SEEK, Player.DISCONTINUITY_REASON_REMOVE -> {
                    val now = System.currentTimeMillis()
                    writes.trySend { repo.left(oldId, old.positionMs, now) }
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) return
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                exo.currentMediaItem?.let { finished(it.episodeId()) }
                if (SleepTimer.state.value == Sleep.EndOfEpisode) SleepTimer.state.value = Sleep.Off
            } else {
                savePosition()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // The download may have been removed after it was loaded. The episode can still be streamed.
            val item = exo.currentMediaItem ?: return
            val uri = item.localConfiguration?.uri
            if (uri != null && uri.scheme != "file" && error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) {
                Streams.forget(this@PlaybackService, uri)
            }
            val row = rows[item.episodeId()] ?: return
            if (uri?.scheme == "file" && row.uri() != uri) scope.launch { load(row.id) }
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) exo.currentMediaItem?.let { finished(it.episodeId()) }
            if (state == Player.STATE_READY) {
                val id = exo.currentMediaItem?.episodeId() ?: return
                val duration = exo.duration
                // Feeds often state no length, or a wrong one.
                if (duration > 0 && duration != rows[id]?.durationMs) {
                    writes.trySend { repo.db.episodes().saveDuration(id, duration) }
                }
            }
        }
    }

    private suspend fun sleep(timer: Sleep) {
        if (timer !is Sleep.At) return
        delay((timer.atMs - SystemClock.elapsedRealtime() - FADE_MS).coerceAtLeast(0))
        try {
            for (step in 19 downTo 0) {
                exo.volume = step / 20f
                delay(FADE_MS / 20)
            }
            exo.pause()
        } finally {
            exo.volume = 1f
        }
        SleepTimer.state.value = Sleep.Off
    }

    // ---- Session ----

    private val callback = object : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
            if (controller.packageName == packageName) commands.add(LOAD).add(AGAIN)
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands.build()).build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand == AGAIN) {
                PlaybackLog.add("App: play tapped while waiting")
                if (!keepGoing.pressed()) exo.pause()
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand != LOAD) return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            return scope.future {
                PlaybackLog.add("App: play episode ${args.getLong(EPISODE)}")
                load(args.getLong(EPISODE))
                SessionResult(SessionResult.RESULT_SUCCESS)
            }
        }

        /** Media3 ignores a play/pause press while the player is empty, so that moment is handled here. */
        override fun onMediaButtonEvent(
            session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent,
        ): Boolean {
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
            if (key.action == KeyEvent.ACTION_DOWN) PlaybackLog.add(
                "Button ${KeyEvent.keyCodeToString(key.keyCode)} from ${controllerInfo.packageName}, ${LogEvents.describe(exo)}",
            )
            val plays = key.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || key.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
                key.keyCode == KeyEvent.KEYCODE_HEADSETHOOK
            if (!plays || key.action != KeyEvent.ACTION_DOWN) return false
            // It may have been stuck since before the listener looked.
            if (exo.mediaItemCount > 0 && keepGoing.pressed()) return true
            if (exo.mediaItemCount > 0 || settings.currentEpisode.value == 0L) return false
            scope.launch { resume(play = true) }
            return true
        }

        /** The heart of "press play and it carries on", also after Android has stopped the app or the phone restarted. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            restore(settings.currentEpisode.value, resuming = true) ?: throw UnsupportedOperationException("Nothing to resume")
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
            startIndex: Int, startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val id = mediaItems.getOrNull(startIndex.coerceAtLeast(0))?.episodeId() ?: 0
            val row = repo.db.episodes().row(id) ?: throw UnsupportedOperationException("Unknown episode")
            repo.queueShow(row.podcastId, id)
            restore(id, resuming = false)!!
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = scope.future {
            mediaItems.mapNotNull { repo.db.episodes().row(it.episodeId())?.toItem() }
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ) = Futures.immediateFuture(LibraryResult.ofItem(folder(ROOT, getString(R.string.app_name)), params))

        override fun onGetItem(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            repo.db.episodes().row(mediaId.toLongOrNull() ?: 0)?.let { LibraryResult.ofItem(it.toItem(), null) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int,
            pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val episodes = repo.db.episodes()
            val items = when (parentId) {
                ROOT -> listOf(folder(CONTINUE, "Continue"), folder(LATEST, "New episodes"), folder(DOWNLOADS, "Downloads"))
                CONTINUE -> episodes.inProgress().first().map { it.toItem() }
                LATEST -> episodes.latest().first().map { it.toItem() }
                DOWNLOADS -> episodes.downloads().first().filter { it.downloaded }.map { it.toItem() }
                else -> emptyList()
            }
            LibraryResult.ofItemList(items.drop(page * pageSize).take(pageSize), params)
        }
    }

    private fun folder(id: String, title: String) = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS).build(),
    ).build()

    companion object {
        /** Whether the listener wants to hear something right now, even if it is still loading. */
        @Volatile var active = false
            private set(value) {
                if (field && !value) lastActive = System.currentTimeMillis()
                field = value
            }
        /** When that ended, or 0 if it hasn't since the app started. */
        @Volatile var lastActive = 0L
            private set

        const val EPISODE = "episode"
        /** Play was tapped in the app while the player was waiting for data. */
        val AGAIN = SessionCommand("app.murmur.AGAIN", Bundle.EMPTY)
        val LOAD = SessionCommand("app.murmur.LOAD", Bundle.EMPTY)
        private const val FADE_MS = 6_000L
        private const val ROOT = "root"
        private const val CONTINUE = "continue"
        private const val LATEST = "latest"
        private const val DOWNLOADS = "downloads"
    }
}
