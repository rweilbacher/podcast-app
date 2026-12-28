package app.murmur.data

/** Pure list logic for the playing list, kept apart from storage so that it is easy to test. */
object Queue {
    /** A show can have thousands of episodes. This is how many are kept either side of the current one. */
    const val WINDOW = 150

    /**
     * Builds the playing list from the list on screen. Played episodes don't come up again, unless the listener picks a
     * played one, which means they are listening again. Those already passed stay, for the button that goes back.
     * Episodes added by hand to the old list stay next in line.
     */
    fun fromList(
        shown: List<EpisodeRow>, startId: Long, old: List<QueueItem>, oldCurrent: Long, oldDirection: Direction,
        direction: Direction = oldDirection,
    ): List<QueueItem> {
        val picked = shown.indexOfFirst { it.id == startId }
        val relisten = shown.getOrNull(picked)?.played == true
        val eligible = shown.filterIndexed { index, row ->
            val passed = if (direction == Direction.DOWN) index <= picked else index >= picked
            passed || relisten || !row.played
        }
        val start = eligible.indexOfFirst { it.id == startId }
        val window = eligible.subList((start - WINDOW).coerceAtLeast(0), (start + WINDOW + 1).coerceAtMost(eligible.size))
        val waiting = ahead(old, oldCurrent, oldDirection).filter { it.added && it.episodeId != startId }
        val waitingIds = waiting.mapTo(HashSet()) { it.episodeId }
        val base = window.filter { it.id !in waitingIds }.map { QueueItem(it.id, 0) }
        return insertNext(base, startId, waiting, direction)
    }

    /** Items still to come, in list order. */
    fun ahead(items: List<QueueItem>, currentId: Long, direction: Direction): List<QueueItem> {
        val at = items.indexOfFirst { it.episodeId == currentId }
        if (at < 0) return items
        return if (direction == Direction.DOWN) items.drop(at + 1) else items.take(at)
    }

    /** Places [new] so that it plays right after the current episode in the direction of travel. */
    fun insertNext(
        items: List<QueueItem>, currentId: Long, new: List<QueueItem>, direction: Direction,
    ): List<QueueItem> {
        val ids = new.mapTo(HashSet()) { it.episodeId }
        val rest = items.filter { it.episodeId !in ids || it.episodeId == currentId }
        val fresh = new.filter { it.episodeId != currentId }
        val at = rest.indexOfFirst { it.episodeId == currentId }
        val insertAt = when {
            at < 0 -> if (direction == Direction.DOWN) 0 else rest.size
            direction == Direction.DOWN -> at + 1
            else -> at
        }
        return rest.take(insertAt) + fresh + rest.drop(insertAt)
    }

    /** Places [new] at the end of the direction of travel. */
    fun insertLast(items: List<QueueItem>, currentId: Long, new: QueueItem, direction: Direction): List<QueueItem> {
        if (new.episodeId == currentId) return items
        val rest = items.filter { it.episodeId != new.episodeId }
        return if (direction == Direction.DOWN) rest + new else listOf(new) + rest
    }

    /** Leaving an episode this close to its end counts as finishing it: 2 minutes, or less for a short one. */
    fun nearEnd(positionMs: Long, durationMs: Long) =
        durationMs > 0 && positionMs > durationMs - (durationMs / 5).coerceAtMost(2 * 60_000)

    fun nextIndex(size: Int, current: Int, direction: Direction): Int? {
        val next = if (direction == Direction.DOWN) current + 1 else current - 1
        return next.takeIf { current in 0 until size && it in 0 until size }
    }
}

/** Names a playing list, so that later changes to the show reach it. */
fun showSource(podcastId: Long, oldestFirst: Boolean, downloadsOnly: Boolean = false) =
    "show:$podcastId:" + (if (oldestFirst) "asc" else "desc") + if (downloadsOnly) DOWNLOADS_ONLY else ""

private const val DOWNLOADS_ONLY = ":downloads"

/** The show whose page the playing list [source] came from, or null for a list of many shows. */
fun showOf(source: String): Long? = source.split(':').takeIf { it[0] == "show" }?.getOrNull(1)?.toLongOrNull()

fun isOldestFirst(source: String) = source.split(':').getOrNull(2) == "asc"

fun isDownloadsOnly(source: String) = source.endsWith(DOWNLOADS_ONLY)

/** Feeds go by date. Files go by name, because a folder is usually an audiobook or a course. */
fun inOrder(newestFirst: List<EpisodeRow>, oldestFirst: Boolean): List<EpisodeRow> = when {
    newestFirst.firstOrNull()?.local == true ->
        newestFirst.sortedWith(compareBy(LocalFiles.naturalOrder) { it.title }).let { if (oldestFirst) it.reversed() else it }
    oldestFirst -> newestFirst.reversed()
    else -> newestFirst
}
