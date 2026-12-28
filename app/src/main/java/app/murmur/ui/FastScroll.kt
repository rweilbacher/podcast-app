package app.murmur.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.murmur.data.EpisodeRow
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val HANDLE = 56.dp
private const val STAY_MS = 1_200L

/**
 * A handle at the right edge for getting far through a long list, with a bubble that says which episode is beside it.
 * It only shows while the list moves. [before] counts the rows above the first episode.
 */
@Composable
fun FastScroll(scroll: LazyListState, episodes: List<EpisodeRow>, before: Int = 0) {
    val long by remember(scroll) {
        derivedStateOf { scroll.layoutInfo.let { it.totalItemsCount > 4 * it.visibleItemsInfo.size.coerceAtLeast(6) } }
    }
    if (!long) return
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val moving = dragging || scroll.isScrollInProgress
    LaunchedEffect(moving) {
        if (!moving) delay(STAY_MS)
        visible = moving
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val track by rememberUpdatedState(with(LocalDensity.current) { (maxHeight - HANDLE).toPx() })
        var dragged by remember { mutableFloatStateOf(0f) }
        // How far through the list it is, from 0 to 1.
        val scrolled by remember(scroll) {
            derivedStateOf {
                val info = scroll.layoutInfo
                val first = info.visibleItemsInfo.firstOrNull() ?: return@derivedStateOf 0f
                val rest = info.totalItemsCount - info.visibleItemsInfo.size
                if (!scroll.canScrollForward) 1f
                else ((first.index - first.offset.toFloat() / first.size.coerceAtLeast(1)) / rest.coerceAtLeast(1)).coerceIn(0f, 1f)
            }
        }
        fun at() = if (dragging) dragged else scrolled

        fun drag(byPx: Float) {
            dragged = (dragged + byPx / track.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val info = scroll.layoutInfo
            val rest = info.totalItemsCount - info.visibleItemsInfo.size
            val target = dragged * rest
            val height = info.visibleItemsInfo.lastOrNull()?.size ?: 0
            if (dragged == 1f) scroll.requestScrollToItem(info.totalItemsCount - 1)
            else scroll.requestScrollToItem(target.toInt(), ((target - target.toInt()) * height).toInt())
        }

        AnimatedVisibility(
            visible, Modifier.align(Alignment.TopEnd).offset { IntOffset(0, (at() * track).roundToInt()) },
            enter = fadeIn(), exit = fadeOut(),
        ) {
            Box(contentAlignment = Alignment.CenterEnd) {
                if (dragging) {
                    // Worked out from the handle and not from the rows on screen, which only follow a frame later.
                    val row = (dragged * (episodes.size + before - 1)).roundToInt()
                    val beside = episodes.getOrNull((row - before).coerceAtLeast(0))
                    beside?.let { Bubble(it, Modifier.padding(end = 64.dp)) }
                }
                Box(
                    // Wider than it looks, so that a thumb finds it.
                    Modifier.size(32.dp, HANDLE).clearAndSetSemantics {}
                        .draggable(
                            rememberDraggableState { drag(it) }, Orientation.Vertical, startDragImmediately = true,
                            onDragStarted = {
                                dragged = scrolled
                                dragging = true
                            },
                            onDragStopped = { dragging = false },
                        )
                        .padding(end = 3.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Box(
                        Modifier.size(if (dragging) 8.dp else 6.dp, HANDLE).background(
                            if (dragging) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            CircleShape,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun Bubble(episode: EpisodeRow, modifier: Modifier) {
    val month = if (episode.local) "" else month(episode.publishedAt)
    val number = episode.numberLabel()
    Surface(
        modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.tertiary,
        contentColor = MaterialTheme.colorScheme.onTertiary, shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(number ?: month.ifEmpty { episode.title.take(24) }, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
            if (number != null && month.isNotEmpty()) Text(month, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}
