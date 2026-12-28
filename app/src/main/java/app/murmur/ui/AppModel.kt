package app.murmur.ui

import android.app.Application
import android.net.ConnectivityManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.murmur.MurmurApp
import app.murmur.data.Direction
import app.murmur.data.DownloadState
import app.murmur.data.EpisodeRow
import app.murmur.data.LocalFiles
import app.murmur.data.Podcast
import app.murmur.data.Queue
import app.murmur.data.Repository
import app.murmur.download.Downloads
import app.murmur.net.NotAFeedException
import app.murmur.net.SearchOutcome
import app.murmur.net.SearchResult
import app.murmur.net.Source
import app.murmur.playback.PlayerConnection
import app.murmur.update.UpdateState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException

/** What the mini player and the player screen show, whether or not the service is running. */
data class NowPlaying(
    val episode: EpisodeRow, val playing: Boolean, val buffering: Boolean, val positionMs: Long, val durationMs: Long,
    val error: String?,
    /** Where the buttons lead. */
    val previous: EpisodeRow?, val next: EpisodeRow?,
    /** What plays by itself after this. */
    val upNext: EpisodeRow?,
)

data class SearchState(
    val query: String = "", val running: Boolean = false, val outcome: SearchOutcome? = null,
    val sources: Set<Source> = Source.entries.toSet(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class AppModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MurmurApp
    val repo: Repository = app.repo
    val settings = app.settings
    val updates = app.updates
    val player = PlayerConnection(app, viewModelScope, repo, settings)

    private val messageQueue = Channel<String>(Channel.BUFFERED)
    val messages = messageQueue.receiveAsFlow()
    private val openShows = Channel<Long>(Channel.BUFFERED)
    /** Shows to navigate to, once their feed has loaded. */
    val showsToOpen = openShows.receiveAsFlow()
    private val openSettings = Channel<Unit>(Channel.CONFLATED)
    val settingsToOpen = openSettings.receiveAsFlow()
    val playerOpen = MutableStateFlow(false)
    val refreshing = MutableStateFlow(false)
    /** What a slow job is doing, shown over the content. */
    val busy = MutableStateFlow<String?>(null)
    val search = MutableStateFlow(SearchState())
    val chart = MutableStateFlow<List<SearchResult>>(emptyList())

    private fun <T> kotlinx.coroutines.flow.Flow<T>.state(initial: T) =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val library = repo.db.podcasts().library().state(null)
    val latest = repo.db.episodes().latest().state(null)
    val inProgress = repo.db.episodes().inProgress().state(emptyList())
    val downloads = repo.db.episodes().downloads().state(null)
    val saved = repo.db.episodes().saved().state(null)
    val subscribedUrls = repo.db.podcasts().subscribedUrls().state(emptyList())
    private val storedQueue = repo.db.queue().observe()
    val queue = storedQueue.state(emptyList())

    val nowPlaying = combine(
        settings.currentEpisode.flow.flatMapLatest { repo.db.episodes().observe(it) }, player.state,
        combine(queue, settings.direction.flow, ::Pair), repo.neighbours,
    ) { episode, state, (list, direction), neighbours ->
        episode?.let {
            val at = list.indexOfFirst { row -> row.id == it.id }
            val live = state.episodeId == it.id
            NowPlaying(
                it, live && state.playing, (live && state.buffering) || state.starting, if (live) state.positionMs else it.positionMs,
                if (live && state.durationMs > 0) state.durationMs else it.durationMs, state.error.takeIf { live },
                neighbours.previous, neighbours.next, Queue.nextIndex(list.size, at, direction)?.let(list::get),
            )
        }
    }.state(null)

    init {
        // Android stops the app to replace it. Pausing first keeps the exact place.
        viewModelScope.launch { updates.state.collect { if (it is UpdateState.Installing) player.pause() } }
        // Opening the app after a while brings the library up to date without asking.
        viewModelScope.launch {
            repo.checkDownloads()
            val stale = System.currentTimeMillis() - 30 * 60_000
            if (repo.db.podcasts().subscribed().any { !it.isLocal && it.refreshedAt < stale }) runCatching { repo.refreshAll() }
        }
    }

    fun say(message: String) {
        messageQueue.trySend(message)
    }

    /** The listener pressed the notice about a new version. The settings show how it goes. */
    fun updateAsked() {
        openSettings.trySend(Unit)
        updates.now()
    }

    private fun job(label: String? = null, block: suspend () -> Unit) = viewModelScope.launch {
        if (label != null) busy.value = label
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            say(explain(e))
        } finally {
            if (label != null) busy.value = null
        }
    }

    private fun explain(e: Exception) = when (e) {
        is NotAFeedException -> "${e.message}."
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
            "Couldn't reach the server. Check your connection."
        is IOException -> e.message?.takeIf { ' ' in it }?.let { "$it." } ?: "Something went wrong with the connection."
        else -> "That didn't work. ${e.message.orEmpty()}".trim()
    }

    fun refreshAll() = viewModelScope.launch {
        if (refreshing.value) return@launch
        refreshing.value = true
        val failed = runCatching { repo.refreshAll() }.getOrDefault(-1)
        refreshing.value = false
        if (failed != 0) say(if (failed == 1) "One show couldn't be updated." else "Some shows couldn't be updated.")
    }

    fun openResult(result: SearchResult) = job("Opening ${result.title}") { openShows.send(repo.open(feedOf(result))) }

    fun subscribe(result: SearchResult) = job("Adding ${result.title}") {
        repo.open(feedOf(result), subscribe = true)
        say("Subscribed to ${result.title}")
    }

    private suspend fun feedOf(result: SearchResult) = result.feedUrl ?: app.directory.feedForAppleId(result.appleId!!)

    fun openAddress(address: String) = job("Opening the address") { openShows.send(repo.open(address)) }

    fun setSubscribed(podcast: Podcast, on: Boolean) = job {
        if (on) repo.subscribe(podcast.id) else repo.unsubscribe(podcast)
    }

    fun runSearch() {
        val state = search.value
        if (state.query.isBlank()) return
        search.value = state.copy(running = true)
        viewModelScope.launch {
            val outcome = app.directory.search(state.query.trim(), state.sources)
            // A newer search may have started meanwhile.
            search.value.let {
                if (it.query == state.query && it.sources == state.sources) search.value = it.copy(running = false, outcome = outcome)
            }
        }
    }

    fun loadChart() = viewModelScope.launch {
        if (chart.value.isEmpty()) runCatching { app.directory.top() }.onSuccess { chart.value = it }
    }

    fun addFiles(uris: List<Uri>) = job("Adding files") {
        if (uris.isNotEmpty()) openShows.send(LocalFiles.addFiles(app, repo, uris))
    }

    fun addFolder(uri: Uri) = job("Adding the folder") { openShows.send(LocalFiles.addFolder(app, repo, uri)) }

    fun importFile(uri: Uri) = job("Importing your shows") {
        val result = repo.import(uri)
        say(
            when {
                result.shows == 0 -> "No shows found in that file."
                else -> listOfNotNull(
                    if (result.answered == result.shows) "Imported ${count(result.shows, "show")}."
                    else "Imported ${result.answered} of ${count(result.shows, "show")}. The rest didn't respond, so import the file again later.",
                    if (result.listened) "Marked ${count(result.played, "episode")} as played" +
                        (if (result.started > 0) " and kept your place in ${result.started}." else ".") else null,
                ).joinToString(" ")
            },
        )
    }

    fun exportOpml(uri: Uri) = job {
        repo.exportOpml(uri)
        say("Subscriptions exported.")
    }

    fun toggleDownload(episode: EpisodeRow) = job {
        when (episode.downloadState) {
            DownloadState.NONE, DownloadState.FAILED -> {
                val wifiOnly = settings.wifiOnlyDownloads.value
                Downloads.enqueue(app, repo, episode.id, wifiOnly)
                if (wifiOnly && app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) {
                    say("This download starts when you're on Wi-Fi.")
                }
            }
            else -> Downloads.delete(app, repo, episode.id)
        }
    }

    /** Picks an unfinished episode up again, in the playing list if it is there and else in its show. */
    fun carryOn(episode: EpisodeRow) = job {
        if (player.state.value.episodeId == episode.id) return@job player.toggle()
        if (storedQueue.first().none { it.id == episode.id }) repo.queueShow(episode.podcastId, episode.id)
        player.jumpTo(episode.id)
    }

    fun setPlayed(id: Long, played: Boolean) = job { repo.setPlayed(id, played) }
    fun setAside(id: Long) = job { repo.db.episodes().setAside(id) }
    fun setNew(id: Long, isNew: Boolean) = job {
        repo.db.episodes().setNew(id, isNew)
        say(if (isNew) "Added to New" else "Removed from New")
    }
    fun setSaved(id: Long, saved: Boolean) = job {
        if (!repo.setSaved(id, saved)) say("You already have ${Repository.MAX_SAVED} bookmarks. Remove one first.")
    }
    fun markAll(ids: List<Long>, played: Boolean) = job { ids.chunked(500).forEach { repo.db.episodes().setPlayed(it, played) } }
    fun playNext(id: Long) = job { repo.playNext(id); say("Plays next") }
    fun playLast(id: Long) = job { repo.playLast(id); say("Added to the end of the list") }
    fun removeFromQueue(id: Long) = job { repo.removeFromQueue(id) }
    fun reorder(ids: List<Long>) = job { repo.reorderQueue(ids) }
    fun setOldestFirst(id: Long, on: Boolean) = job { repo.setOldestFirst(id, on) }
    fun setDirection(id: Long, direction: Direction) = job { repo.setPlayUp(id, direction == Direction.UP) }
    fun setAutoDownload(id: Long, on: Boolean) = job { repo.db.podcasts().setAutoDownload(id, on) }
}
