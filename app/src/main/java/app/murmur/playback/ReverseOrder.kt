package app.murmur.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ShuffleOrder

/**
 * Walks the playing list from bottom to top. ExoPlayer asks its shuffle order what comes next, so a reversed order plus
 * shuffle mode gives gapless playback, preloading and correct next and previous buttons while going up the list.
 */
@OptIn(UnstableApi::class)
class ReverseOrder(private val size: Int) : ShuffleOrder {
    override fun getLength() = size
    override fun getNextIndex(index: Int) = if (index > 0) index - 1 else C.INDEX_UNSET
    override fun getPreviousIndex(index: Int) = if (index + 1 < size) index + 1 else C.INDEX_UNSET
    override fun getFirstIndex() = if (size > 0) size - 1 else C.INDEX_UNSET
    override fun getLastIndex() = if (size > 0) 0 else C.INDEX_UNSET
    override fun cloneAndInsert(insertionIndex: Int, insertionCount: Int) = ReverseOrder(size + insertionCount)
    override fun cloneAndRemove(indexFrom: Int, indexToExclusive: Int) = ReverseOrder(size - (indexToExclusive - indexFrom))
    override fun cloneAndClear() = ReverseOrder(0)
}
