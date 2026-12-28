package app.murmur.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import app.murmur.download.Downloads
import app.murmur.net.Directory
import app.murmur.net.FeedParser
import app.murmur.net.NotAFeedException
import app.murmur.net.Opml
import app.murmur.net.ParsedEpisode
import app.murmur.net.ParsedFeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/** [answered] of [shows] feeds could be read. The rest only counts for a file with listening history. */
data class ImportResult(
    val answered: Int, val shows: Int, val played: Int = 0, val started: Int = 0, val listened: Boolean = false,
)

class Repository(
    private val context: Context,
    val db: MurmurDb,
    private val http: OkHttpClient,
    private val directory: Directory,
    private val settings: Settings,
) {
    private val queueLock = Mutex()

    // ---- Feeds ----

    /**
     * Opens whatever address the listener gave: a feed, an Apple Podcasts link or a direct audio file. Returns the id
     * of the show it belongs to. A show opened this way isn't in the library until the listener subscribes.
     */
    suspend fun open(address: String, subscribe: Boolean = false): Long = withContext(Dispatchers.IO) {
        val url = normalise(address)
        Directory.appleId(url)?.let { return@withContext open(directory.feedForAppleId(it), subscribe) }
        val known = db.podcasts().byUrl(url)
        if (known != null) {
            // A stale preview is still worth showing when the refresh fails.
            if (!known.isLocal) runCatching { refresh(known) }
            if (subscribe) subscribe(known.id)
            return@withContext known.id
        }
        val request = Request.Builder().url(url).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("The server answered with an error (${response.code})")
            val type = response.header("Content-Type").orEmpty()
            if (type.startsWith("audio/")) return@withContext addAudioUrl(url)
            val feed = response.body.byteStream().use(FeedParser::parse)
            val id = db.podcasts().insert(
                Podcast(feedUrl = url, title = feed.title, subscribed = subscribe),
            )
            store(db.podcasts().get(id)!!, feed, response.header("ETag"), response.header("Last-Modified"))
            id
        }
    }

    private suspend fun addAudioUrl(url: String): Long {
        val podcast = localCollection(LocalFiles.MY_FILES, "My files")
        val name = Uri.decode(url.substringBefore('?').substringAfterLast('/')).substringBeforeLast('.')
        db.episodes().insert(
            listOf(Episode(podcastId = podcast, guid = url, title = name.ifBlank { url }, audioUrl = url, publishedAt = System.currentTimeMillis())),
        )
        return podcast
    }

    suspend fun localCollection(key: String, title: String): Long {
        db.podcasts().byUrl(key)?.let {
            if (!it.subscribed) db.podcasts().setSubscribed(it.id, true)
            return it.id
        }
        return db.podcasts().insert(Podcast(feedUrl = key, title = title, subscribed = true))
    }

    /** Fetches one feed. Returns the ids of episodes that were not known before. */
    suspend fun refresh(podcast: Podcast): List<Long> = withContext(Dispatchers.IO) {
        if (podcast.isLocal) return@withContext LocalFiles.rescan(context, this@Repository, podcast)
        val request = Request.Builder().url(podcast.feedUrl).apply {
            podcast.etag?.let { header("If-None-Match", it) }
            podcast.lastModified?.let { header("If-Modified-Since", it) }
        }.build()
        http.newCall(request).execute().use { response ->
            if (response.code == 304) {
                db.podcasts().touch(podcast.id, System.currentTimeMillis())
                return@withContext emptyList()
            }
            if (!response.isSuccessful) throw IOException("The server answered with an error (${response.code})")
            val feed = response.body.byteStream().use(FeedParser::parse)
            store(podcast, feed, response.header("ETag"), response.header("Last-Modified"))
        }
    }

    private suspend fun store(podcast: Podcast, feed: ParsedFeed, etag: String?, lastModified: String?): List<Long> {
        val fresh = db.withTransaction {
            // Read again: the listener may have subscribed or changed a switch while the feed was loading.
            val current = db.podcasts().get(podcast.id) ?: return@withTransaction emptyList()
            db.podcasts().update(
                current.copy(
                    title = feed.title, author = feed.author, description = feed.description,
                    artworkUrl = feed.artworkUrl ?: current.artworkUrl, refreshedAt = System.currentTimeMillis(),
                    etag = etag, lastModified = lastModified,
                ),
            )
            val known = db.episodes().guids(podcast.id).associate { it.guid to it.id }
            val (old, new) = feed.episodes.distinctBy { it.guid }.partition { it.guid in known }
            for (e in old) {
                db.episodes().updateFromFeed(
                    known.getValue(e.guid), e.title, e.description, e.audioUrl, e.artworkUrl, e.publishedAt,
                    e.durationMs, e.sizeBytes, e.number, e.season, counted = !feed.numbered,
                )
            }
            // The back catalogue isn't new, and neither are old episodes that a feed lists again under another id.
            val newSince = current.refreshedAt - NEW_GRACE_MS
            val ids = db.episodes().insert(
                new.map {
                    it.toEpisode(podcast.id).copy(
                        isNew = current.subscribed && current.refreshedAt > 0 && (it.publishedAt == 0L || it.publishedAt > newSince),
                    )
                },
            ).filter { it > 0 }
            if (!feed.numbered) {
                db.episodes().numbers(podcast.id).forEachIndexed { index, row ->
                    if (row.number != index + 1) db.episodes().setNumber(row.id, index + 1)
                }
            }
            ids
        }
        extendQueue(podcast.id, fresh)
        return fresh
    }

    private fun ParsedEpisode.toEpisode(podcastId: Long) = Episode(
        podcastId = podcastId, guid = guid, title = title, description = description, audioUrl = audioUrl,
        artworkUrl = artworkUrl, publishedAt = publishedAt, durationMs = durationMs, sizeBytes = sizeBytes,
        number = number, season = season,
    )

    /** Refreshes every subscription. Returns how many feeds failed. */
    suspend fun refreshAll(): Int = coroutineScope {
        val gate = Semaphore(6)
        db.podcasts().subscribed().map { podcast ->
            async {
                gate.withPermit {
                    runCatching {
                        val fresh = refresh(podcast)
                        // A first fetch returns the whole back catalogue, which nobody wants downloaded.
                        if (podcast.autoDownload && podcast.refreshedAt > 0) {
                            fresh.take(5).forEach { Downloads.enqueue(context, this@Repository, it, settings.wifiOnlyDownloads.value) }
                        }
                    }.isFailure
                }
            }
        }.awaitAll().count { it }.also {
            db.podcasts().deletePreviews(System.currentTimeMillis() - PREVIEW_KEEP_MS)
        }
    }

    /** Only what comes out from now on counts as new. */
    suspend fun subscribe(id: Long) = db.podcasts().setSubscribed(id, true)

    suspend fun unsubscribe(podcast: Podcast) {
        if (podcast.isLocal) {
            LocalFiles.release(context, db.episodes().withFiles(podcast.id), podcast)
            db.podcasts().delete(podcast.id)
        } else {
            db.podcasts().setSubscribed(podcast.id, false)
            db.episodes().clearNew(podcast.id)
        }
    }

    /** Takes an OPML file or a Podcast Addict backup. */
    suspend fun import(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        fun input() = context.contentResolver.openInputStream(uri) ?: throw IOException("Couldn't read the file")
        if (!input().use(PodcastAddict::isBackup)) {
            val feeds = input().use(Opml::parse)
            return@withContext ImportResult(subscribeAll(feeds), feeds.size)
        }
        val shows = input().use { PodcastAddict.read(it, context.cacheDir) }
        // The same feed may already be here under a slightly different address.
        val known = db.podcasts().all().associate { Directory.feedKey(it.feedUrl) to it.feedUrl }
        val feeds = shows.map { (known[Directory.feedKey(it.feedUrl)] ?: it.feedUrl) to it.title }
        val ok = subscribeAll(feeds)
        var played = 0
        var started = 0
        for ((show, feed) in shows.zip(feeds)) {
            val podcast = runCatching { normalise(feed.first) }.getOrNull()?.let { db.podcasts().byUrl(it) } ?: continue
            db.withTransaction {
                val mine = db.episodes().forMatching(podcast.id)
                for ((theirs, episode) in PodcastAddict.match(show.episodes, mine)) {
                    // What was heard in Murmur stays as it is.
                    if (episode.id == settings.currentEpisode.value || episode.played) continue
                    if (theirs.played) {
                        db.episodes().importPlayed(episode.id, theirs.playedAt)
                        played++
                    } else if (episode.positionMs == 0L) {
                        db.episodes().savePosition(episode.id, theirs.positionMs, theirs.playedAt)
                        started++
                    }
                }
            }
        }
        ImportResult(ok, feeds.size, played, started, listened = true)
    }

    /** Returns how many of the feeds answered. */
    private suspend fun subscribeAll(feeds: List<Pair<String, String>>): Int {
        val gate = Semaphore(6)
        return coroutineScope {
            feeds.map { (url, title) ->
                async {
                    gate.withPermit {
                        val address = runCatching { normalise(url) }.getOrNull() ?: return@withPermit false
                        runCatching { open(address, subscribe = true) }.isSuccess ||
                            // Keep a feed that is only unreachable right now, but not something that isn't a feed.
                            runCatching {
                                if (db.podcasts().byUrl(address) == null) {
                                    db.podcasts().insert(Podcast(feedUrl = address, title = title, subscribed = true))
                                }
                            }.let { false }
                    }
                }
            }.awaitAll().count { it }
        }
    }

    suspend fun exportOpml(uri: Uri) = withContext(Dispatchers.IO) {
        val feeds = db.podcasts().subscribed().filter { !it.isLocal }.map { it.feedUrl to it.title }
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(Opml.write(feeds).toByteArray()) }
            ?: throw IOException("Couldn't write the file")
    }

    // ---- Playing list ----

    /**
     * Where the buttons for the previous and the next episode lead. Within a show they go by release, next being the
     * newer episode, whatever the sort order and the direction the list plays in. Elsewhere next is the one below.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val neighbours: Flow<Neighbours> = combine(settings.currentEpisode.flow, settings.queueSource.flow, ::Pair)
        .flatMapLatest { (id, source) ->
            val episode = db.episodes().row(id) ?: return@flatMapLatest flowOf(Neighbours())
            val downloadsOnly = isDownloadsOnly(source)
            when {
                showOf(source) != episode.podcastId -> {
                    // An episode added by hand may play amid a show's list, which is still walked by release.
                    val show = showOf(source)?.let { db.podcasts().get(it) }
                    val down = show == null || isOldestFirst(source) != show.isLocal
                    db.queue().observe().map { around(it, id, down) }
                }
                episode.local -> db.episodes().ofPodcast(episode.podcastId).map { around(inOrder(it, oldestFirst = false), id, true) }
                else -> combine(db.episodes().older(id, downloadsOnly), db.episodes().newer(id, downloadsOnly), ::Neighbours)
            }
        }.distinctUntilChanged()

    private fun around(list: List<EpisodeRow>, id: Long, down: Boolean): Neighbours {
        val at = list.indexOfFirst { it.id == id }
        if (at < 0) return Neighbours()
        val above = list.getOrNull(at - 1)
        val below = list.getOrNull(at + 1)
        return if (down) Neighbours(above, below) else Neighbours(below, above)
    }

    /** The buttons also reach episodes the playing list leaves out, such as played ones. The list is then built around them. */
    suspend fun ensureQueued(episodeId: Long) {
        if (db.queue().items().any { it.episodeId == episodeId }) return
        val episode = db.episodes().row(episodeId) ?: return
        queueShow(episode.podcastId, episodeId, isDownloadsOnly(settings.queueSource.value))
    }

    /** Makes the list on screen the playing list. */
    suspend fun setQueue(shown: List<EpisodeRow>, startId: Long, source: String, direction: Direction) = queueLock.withLock {
        val old = db.queue().items()
        val list = Queue.fromList(shown, startId, old, settings.currentEpisode.value, settings.direction.value, direction)
        db.queue().replace(list)
        settings.direction.value = direction
        settings.queueSource.value = source
    }

    /** Makes a show's page the playing list, with the order and direction set there. */
    suspend fun queueShow(podcastId: Long, startId: Long, downloadsOnly: Boolean = false) {
        val show = db.podcasts().get(podcastId) ?: return
        val shown = inOrder(db.episodes().ofPodcast(podcastId).first(), show.oldestFirst)
            .filter { !downloadsOnly || it.downloaded || it.id == startId }
        setQueue(shown, startId, showSource(podcastId, show.oldestFirst, downloadsOnly), show.direction)
    }

    suspend fun setPlayUp(podcastId: Long, up: Boolean) {
        db.podcasts().setPlayUp(podcastId, up)
        requeue(podcastId)
    }

    suspend fun setOldestFirst(podcastId: Long, on: Boolean) {
        db.podcasts().setOldestFirst(podcastId, on)
        requeue(podcastId)
    }

    /** Turning a show around while it plays also turns around what comes next. */
    private suspend fun requeue(podcastId: Long) {
        val source = settings.queueSource.value
        if (!source.startsWith("show:$podcastId:")) return
        val current = db.episodes().row(settings.currentEpisode.value) ?: return
        // An episode added by hand from another show is playing. The show's list follows after it as it was.
        if (current.podcastId != podcastId) return
        queueShow(podcastId, current.id, isDownloadsOnly(source))
    }

    suspend fun playNext(episodeId: Long) = editQueue { items, current ->
        Queue.insertNext(items, current, listOf(QueueItem(episodeId, 0, added = true)), settings.direction.value)
    }

    suspend fun playLast(episodeId: Long) = editQueue { items, current ->
        Queue.insertLast(items, current, QueueItem(episodeId, 0, added = true), settings.direction.value)
    }

    suspend fun removeFromQueue(episodeId: Long) = editQueue { items, _ -> items.filter { it.episodeId != episodeId } }

    suspend fun reorderQueue(ids: List<Long>) = editQueue { items, _ ->
        val rank = ids.withIndex().associate { it.value to it.index }
        items.sortedBy { rank[it.episodeId] ?: Int.MAX_VALUE }
    }

    /** New episodes of the show that is playing join its list, so that going up reaches them. */
    private suspend fun extendQueue(podcastId: Long, fresh: List<Long>) {
        if (fresh.isEmpty()) return
        val newestFirst = when (settings.queueSource.value) {
            "show:$podcastId:desc" -> true
            "show:$podcastId:asc" -> false
            else -> return
        }
        editQueue { items, _ ->
            if (items.size >= Queue.WINDOW) return@editQueue items
            val known = items.mapTo(HashSet()) { it.episodeId }
            val add = fresh.filter { it !in known }.map { QueueItem(it, 0) }
            if (newestFirst) add + items else items + add.reversed()
        }
    }

    private suspend fun editQueue(edit: (List<QueueItem>, Long) -> List<QueueItem>) = queueLock.withLock {
        db.queue().replace(edit(db.queue().items(), settings.currentEpisode.value))
    }

    // ---- Episodes ----

    suspend fun setPlayed(id: Long, played: Boolean) {
        db.episodes().setPlayed(listOf(id), played)
        if (played && settings.deletePlayedDownloads.value) Downloads.delete(context, this, id)
    }

    /** The listener went on to another episode. */
    suspend fun left(id: Long, positionMs: Long, at: Long) {
        val duration = db.episodes().row(id)?.durationMs ?: return
        if (Queue.nearEnd(positionMs, duration)) setPlayed(id, true) else db.episodes().savePosition(id, positionMs, at)
    }

    /** False when all places for bookmarks are taken. */
    suspend fun setSaved(id: Long, saved: Boolean): Boolean {
        if (saved) return db.episodes().save(id, System.currentTimeMillis(), MAX_SAVED) > 0
        db.episodes().unsave(id)
        return true
    }

    /** Forgets downloads whose file is gone, for example after moving to a new phone. */
    suspend fun checkDownloads() = withContext(Dispatchers.IO) {
        db.episodes().downloaded().filter { it.filePath == null || !File(it.filePath).exists() }
            .forEach { db.episodes().clearDownload(it.id) }
    }

    companion object {
        /** Few enough that bookmarks get listened to instead of piling up. */
        const val MAX_SAVED = 10

        /** Episodes sometimes reach a feed days after their own date. */
        private const val NEW_GRACE_MS = 7 * 24 * 3600_000L
        private const val PREVIEW_KEEP_MS = 7 * 24 * 3600_000L

        fun normalise(address: String): String {
            var url = address.trim()
            for (scheme in listOf("feed:", "pcast:", "podcast:", "itpc:")) {
                if (url.startsWith(scheme, true)) url = url.substring(scheme.length).removePrefix("//")
            }
            if (!url.contains("://")) url = "https://$url"
            return url.toHttpUrlOrNull()?.toString() ?: throw NotAFeedException()
        }

        /** True when search text is really an address. */
        fun looksLikeAddress(text: String): Boolean {
            val t = text.trim()
            return t.isNotEmpty() && ' ' !in t && (t.contains("://") || Regex("^[\\w-]+(\\.[\\w-]+)+(/.*)?$").matches(t))
        }
    }
}

data class Neighbours(val previous: EpisodeRow? = null, val next: EpisodeRow? = null)
