package app.murmur

import app.murmur.data.Direction.DOWN
import app.murmur.data.Direction.UP
import app.murmur.data.DownloadState
import app.murmur.data.EpisodeRow
import app.murmur.data.LocalFiles
import app.murmur.data.Queue
import app.murmur.data.QueueItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueTest {
    private fun row(id: Long, played: Boolean = false) = EpisodeRow(
        id, 1, "e$id", "http://x/$id", 0, 0, 0, 0, played, 0, DownloadState.NONE, null, "show", null, false,
    )
    private fun items(vararg ids: Long) = ids.map { QueueItem(it, 0) }
    private fun List<QueueItem>.ids() = map { it.episodeId }

    @Test fun `direction decides what comes next and stops at the ends`() {
        assertEquals(2, Queue.nextIndex(5, 1, DOWN))
        assertEquals(0, Queue.nextIndex(5, 1, UP))
        assertNull(Queue.nextIndex(5, 4, DOWN))
        assertNull(Queue.nextIndex(5, 0, UP))
        assertNull(Queue.nextIndex(5, -1, DOWN))
    }

    @Test fun `the last two minutes count as finished`() {
        val minute = 60_000L
        assertTrue(Queue.nearEnd(58 * minute + 1, 60 * minute))
        assertFalse(Queue.nearEnd(58 * minute, 60 * minute))
        assertFalse(Queue.nearEnd(2 * minute, 4 * minute))
        assertFalse(Queue.nearEnd(5 * minute, 0))
    }

    @Test fun `played episodes don't come up again, but going back reaches them`() {
        val shown = listOf(row(1), row(2, played = true), row(3), row(4, played = true), row(5))
        assertEquals(listOf(1L, 2L, 3L, 5L), Queue.fromList(shown, 3, emptyList(), 0, DOWN).ids())
        assertEquals(listOf(1L, 3L, 4L, 5L), Queue.fromList(shown, 3, emptyList(), 0, UP).ids())
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), Queue.fromList(shown, 2, emptyList(), 0, DOWN).ids())
    }

    @Test fun `episodes added by hand survive a change of list and stay next`() {
        val old = items(10, 11) + QueueItem(12, 0, added = true)
        val shown = listOf(row(1), row(2), row(3))
        assertEquals(listOf(1L, 2L, 12L, 3L), Queue.fromList(shown, 2, old, 10, DOWN).ids())
        val above = listOf(QueueItem(12, 0, added = true)) + items(10)
        assertEquals(listOf(1L, 12L, 2L, 3L), Queue.fromList(shown, 2, above, 10, UP).ids())
    }

    @Test fun `turning around keeps episodes added by hand next`() {
        val shown = listOf(row(1), row(2), row(3))
        val old = items(1, 2) + QueueItem(12, 0, added = true) + items(3)
        assertEquals(listOf(1L, 12L, 2L, 3L), Queue.fromList(shown, 2, old, 2, DOWN, UP).ids())
    }

    @Test fun `play next and play last follow the direction`() {
        val new = QueueItem(9, 0, added = true)
        assertEquals(listOf(1L, 2L, 9L, 3L), Queue.insertNext(items(1, 2, 3), 2, listOf(new), DOWN).ids())
        assertEquals(listOf(1L, 9L, 2L, 3L), Queue.insertNext(items(1, 2, 3), 2, listOf(new), UP).ids())
        assertEquals(listOf(1L, 2L, 3L, 9L), Queue.insertLast(items(1, 2, 3), 2, new, DOWN).ids())
        assertEquals(listOf(9L, 1L, 2L, 3L), Queue.insertLast(items(1, 2, 3), 2, new, UP).ids())
        assertEquals(listOf(2L, 1L, 3L), Queue.insertNext(items(1, 2, 3), 2, listOf(QueueItem(1, 0)), DOWN).ids())
    }

    @Test fun `long shows are cut to a window around the start`() {
        val shown = (1L..1000L).map { row(it) }
        val ids = Queue.fromList(shown, 500, emptyList(), 0, DOWN).ids()
        assertEquals(350L, ids.first())
        assertEquals(650L, ids.last())
    }

    @Test fun `file names sort by number`() {
        assertEquals(listOf("Part 1", "part 2", "Part 10"), listOf("Part 10", "part 2", "Part 1").sortedWith(LocalFiles.naturalOrder))
    }
}
