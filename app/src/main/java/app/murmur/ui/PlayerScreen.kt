package app.murmur.ui

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import app.murmur.data.Direction
import app.murmur.data.EpisodeRow
import app.murmur.data.Queue
import app.murmur.data.Setting
import app.murmur.playback.Sleep
import app.murmur.playback.SleepTimer
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.util.Locale
import kotlin.math.roundToInt

private enum class Sheet { LIST, SPEED, SLEEP, SKIP }

@Composable
private fun artworkColor(url: String?): Color? {
    val context = LocalContext.current
    return produceState<Color?>(null, url) {
        value = url?.let {
            val request = ImageRequest.Builder(context).data(it).size(128).allowHardware(false).build()
            val image = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image ?: return@let null
            withContext(Dispatchers.Default) {
                // The default filters throw away oranges and browns, which are common on covers.
                val palette = Palette.from(image.toBitmap()).clearFilters().generate()
                (palette.vibrantSwatch ?: palette.mutedSwatch ?: palette.dominantSwatch)?.let { swatch -> Color(swatch.rgb) }
            }
        }
    }.value
}

@Composable
fun PlayerScreen(now: NowPlaying, model: AppModel, snackbar: SnackbarHostState, onNotes: () -> Unit, onClose: () -> Unit) {
    val settings = model.settings
    val back by settings.skipBackSec.flow.collectAsStateWithLifecycle()
    val forward by settings.skipForwardSec.flow.collectAsStateWithLifecycle()
    val speed by settings.speed.flow.collectAsStateWithLifecycle()
    val sleep by SleepTimer.state.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var pulled by remember { mutableFloatStateOf(0f) }

    val base = MaterialTheme.colorScheme.background
    val tint by animateColorAsState(artworkColor(now.episode.artworkUrl)?.copy(alpha = 0.42f)?.compositeOver(base) ?: base, label = "tint")

    Box(
        Modifier.fillMaxSize().offset { IntOffset(0, pulled.roundToInt()) }
            .background(Brush.verticalGradient(0f to tint, 0.7f to base)).background(Color.Transparent)
            // Stops taps from reaching the screen underneath.
            .clickable(enabled = true, indication = null, interactionSource = null, onClick = {})
            .draggable(
                rememberDraggableState { pulled = (pulled + it).coerceAtLeast(0f) }, Orientation.Vertical,
                onDragStopped = { velocity ->
                    if (pulled > 300 || velocity > 1500) onClose() else pulled = 0f
                },
            ),
    ) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose, Modifier.offset(x = (-12).dp)) { Icon(Icons.Rounded.KeyboardArrowDown, "Close player", Modifier.size(30.dp)) }
                Spacer(Modifier.weight(1f))
                IconButton(onNotes, Modifier.offset(x = 12.dp)) { Icon(Icons.AutoMirrored.Rounded.Notes, "Show notes") }
            }
            Box(Modifier.weight(1f).padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                Artwork(
                    now.episode.artworkUrl, now.episode.podcastTitle,
                    Modifier.widthIn(max = 360.dp).aspectRatio(1f, matchHeightConstraintsFirst = false).shadow(20.dp, MaterialTheme.shapes.large), 20.dp,
                )
            }
            Text(
                now.episode.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                now.error ?: listOfNotNull(now.episode.podcastTitle, now.episode.numberLabel()).joinToString("  ·  "), Modifier.padding(top = 5.dp), style = MaterialTheme.typography.bodyMedium,
                color = if (now.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(14.dp))
            Scrubber(now, model.player::seekTo)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkipButton(back, false, model.player::skipBack, { sheet = Sheet.SKIP })
                PlayButton(now.playing, now.buffering, 80.dp, model.player::toggle)
                SkipButton(forward, true, model.player::skipForward, { sheet = Sheet.SKIP })
            }
            Spacer(Modifier.height(10.dp))
            NextCard(now, model) { sheet = Sheet.LIST }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Tool(Icons.Rounded.Speed, speedLabel(speed), "Speed", speed != 1f) { sheet = Sheet.SPEED }
                Tool(Icons.Rounded.Bedtime, sleepLabel(sleep), "Sleep timer", sleep != Sleep.Off) { sheet = Sheet.SLEEP }
                Tool(Icons.AutoMirrored.Rounded.QueueMusic, "List", "Playing list", false) { sheet = Sheet.LIST }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
    when (sheet) {
        Sheet.LIST -> QueueSheet(now, model) { sheet = null }
        Sheet.SPEED -> SpeedSheet(settings.speed) { sheet = null }
        Sheet.SLEEP -> SleepSheet(sleep) { sheet = null }
        Sheet.SKIP -> SkipSheet(model) { sheet = null }
        null -> {}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Scrubber(now: NowPlaying, onSeek: (Long) -> Unit) {
    // While a finger is down, the thumb follows it and not the player.
    var dragged by remember(now.episode.id) { mutableStateOf<Float?>(null) }
    val duration = now.durationMs.coerceAtLeast(1)
    val value = dragged ?: (now.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val shown = (value * duration).toLong()
    val slider = remember { SliderState() }
    slider.value = value
    Slider(
        slider, { dragged = it }, enabled = now.durationMs > 0,
        onValueChangeFinished = {
            dragged?.let { onSeek((it * duration).toLong()) }
            dragged = null
        },
        modifier = Modifier.semantics {
            contentDescription = "Position"
            stateDescription = "${clock(shown)} of ${clock(now.durationMs)}"
        },
        thumb = { Box(Modifier.padding(2.dp).size(18.dp).background(MaterialTheme.colorScheme.primary, CircleShape)) },
        track = {
            SliderDefaults.Track(
                it, Modifier.height(6.dp), thumbTrackGapSize = 0.dp, drawStopIndicator = null,
                colors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
            )
        },
    )
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        Text(clock(shown), style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.weight(1f))
        Text("-" + clock(now.durationMs - shown), style = MaterialTheme.typography.labelMedium)
    }
}

/** Says what plays next and lets the listener turn around, so the effect of the arrows is visible at once. */
@Composable
private fun NextCard(now: NowPlaying, model: AppModel, onOpen: () -> Unit) {
    val queue by model.queue.collectAsStateWithLifecycle()
    val direction by model.settings.direction.flow.collectAsStateWithLifecycle()
    val next = Queue.nextIndex(queue.size, queue.indexOfFirst { it.id == now.episode.id }, direction)?.let { queue[it] }
    Surface(onOpen, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)) {
        Row(Modifier.padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Next", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    next?.title ?: if (direction == Direction.DOWN) "End of the list" else "Top of the list",
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            DirectionSwitch(direction, { model.settings.direction.value = it })
        }
    }
}

@Composable
private fun Tool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, description: String, on: Boolean, onClick: () -> Unit) {
    val ink = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Column(
        Modifier.clickable(onClickLabel = description, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, description, tint = ink)
        Text(label, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.labelMedium, color = ink)
    }
}

fun speedLabel(speed: Float) = String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.') + "×"

@Composable
private fun sleepLabel(sleep: Sleep): String = when (sleep) {
    Sleep.Off -> "Sleep"
    Sleep.EndOfEpisode -> "This episode"
    is Sleep.At -> produceState("", sleep) {
        while (true) {
            value = clock(sleep.atMs - SystemClock.elapsedRealtime())
            delay(1_000)
        }
    }.value
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(now: NowPlaying, model: AppModel, onClose: () -> Unit) {
    val stored by model.queue.collectAsStateWithLifecycle()
    val direction by model.settings.direction.flow.collectAsStateWithLifecycle()
    var list by remember { mutableStateOf(stored) }
    val at = stored.indexOfFirst { it.id == now.episode.id }
    val scroll = rememberLazyListState((at - 2).coerceAtLeast(0))
    val drag = rememberReorderableLazyListState(scroll) { from, to ->
        list = list.toMutableList().apply { add(to.index, removeAt(from.index)) }
    }
    LaunchedEffect(stored) { if (!drag.isAnyItemDragging) list = stored }

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Playing list", style = MaterialTheme.typography.headlineSmall)
                Text(
                    if (direction == Direction.DOWN) "Going down" else "Going up", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DirectionSwitch(direction, { model.settings.direction.value = it })
        }
        LazyColumn(Modifier.fillMaxWidth(), scroll) {
            items(list, key = { it.id }) { episode ->
                ReorderableItem(drag, episode.id) {
                    QueueRow(
                        episode, episode.id == now.episode.id,
                        Modifier.draggableHandle(onDragStopped = { model.reorder(list.map { it.id }) }),
                        { model.player.jumpTo(episode.id) }, { model.removeFromQueue(episode.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueRow(episode: EpisodeRow, current: Boolean, handle: Modifier, onPlay: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (current) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(enabled = !current, onClickLabel = "Play", onClick = onPlay)
            .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (current) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
        Column(Modifier.weight(1f)) {
            Text(episode.title, color = ink, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (current) "Now playing" else listOf(episode.podcastTitle, episode.detail()).filter { it.isNotEmpty() }.joinToString("  ·  "),
                color = if (current) ink else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!current) IconButton(onRemove) { Icon(Icons.Rounded.Close, "Take off the list", Modifier.size(20.dp)) }
        IconButton({}, handle) { Icon(Icons.Rounded.DragHandle, "Move", tint = ink) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SpeedSheet(setting: Setting<Float>, onClose: () -> Unit) {
    val speed by setting.flow.collectAsStateWithLifecycle()
    ModalBottomSheet(onClose) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
            Text("Speed", style = MaterialTheme.typography.headlineSmall)
            Text(speedLabel(speed), style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(top = 12.dp))
            Slider(speed, { setting.value = (it * 20).roundToInt() / 20f }, valueRange = 0.5f..3f)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (preset in listOf(1f, 1.2f, 1.5f, 1.75f, 2f)) FilterChip(speed == preset, { setting.value = preset }, { Text(speedLabel(preset)) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SleepSheet(sleep: Sleep, onClose: () -> Unit) {
    fun set(value: Sleep) {
        SleepTimer.state.value = value
        onClose()
    }
    ModalBottomSheet(onClose) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
            Text("Stop playing after", style = MaterialTheme.typography.headlineSmall)
            FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (minutes in listOf(5, 10, 15, 30, 45, 60)) {
                    FilterChip(false, { set(Sleep.At(SystemClock.elapsedRealtime() + minutes * 60_000L)) }, { Text("$minutes min") })
                }
                FilterChip(sleep == Sleep.EndOfEpisode, { set(Sleep.EndOfEpisode) }, { Text("This episode") })
                if (sleep != Sleep.Off) FilterChip(false, { set(Sleep.Off) }, { Text("Turn off") })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SkipSheet(model: AppModel, onClose: () -> Unit) {
    ModalBottomSheet(onClose) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 28.dp)) { SkipLengths(model) }
    }
}
