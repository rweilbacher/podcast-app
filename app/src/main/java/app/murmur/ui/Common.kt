package app.murmur.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.murmur.data.Direction
import app.murmur.data.DownloadState
import app.murmur.data.EpisodeRow
import coil3.compose.AsyncImage

/** Artwork over a tile with the show's initial, which stays visible while loading or when there is no picture. */
@Composable
fun Artwork(url: String?, title: String, modifier: Modifier = Modifier, corner: Dp = 12.dp) {
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "~",
            style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        AsyncImage(url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

/** Stretches content that scrolls sideways over the padding [edge] of whatever is around it. */
fun Modifier.edgeToEdge(edge: Dp) = layout { measurable, constraints ->
    val extra = edge.roundToPx()
    val width = constraints.maxWidth + 2 * extra
    val content = measurable.measure(constraints.copy(minWidth = constraints.minWidth.coerceAtMost(width), maxWidth = width))
    layout(constraints.maxWidth, content.height) { content.place(-extra, 0) }
}

/** Two arrows, one lit: which way the list plays when an episode ends. */
@Composable
fun DirectionSwitch(direction: Direction, onChange: (Direction) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).selectableGroup()
            .semantics { contentDescription = "Play direction" },
    ) {
        for (option in Direction.entries) {
            val on = option == direction
            val fill by animateColorAsState(if (on) MaterialTheme.colorScheme.tertiary else Color.Transparent, label = "fill")
            val ink by animateColorAsState(
                if (on) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onSurfaceVariant, label = "ink",
            )
            Box(
                Modifier.size(48.dp, 44.dp).clip(CircleShape).background(fill)
                    .selectable(on, role = Role.RadioButton) { onChange(option) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (option == Direction.DOWN) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                    if (option == Direction.DOWN) "Down the list" else "Up the list", tint = ink, modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/** A round arrow with the number of seconds inside. Holding it opens the setting. */
@Composable
fun SkipButton(seconds: Int, forward: Boolean, onClick: () -> Unit, onHold: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(64.dp).combinedClickable(
            interactionSource = remember { MutableInteractionSource() }, indication = ripple(bounded = false, radius = 32.dp),
            role = Role.Button, onLongClickLabel = "Change how far this skips", onLongClick = onHold, onClick = onClick,
        ).semantics { contentDescription = if (forward) "Forward $seconds seconds" else "Back $seconds seconds" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Replay, null, Modifier.size(46.dp).scale(if (forward) -1f else 1f, 1f))
        Text(
            "$seconds", Modifier.padding(top = 4.dp), fontWeight = FontWeight.Bold,
            fontSize = if (seconds > 99) 10.sp else 12.sp, style = MaterialTheme.typography.labelMedium,
        )
    }
}

/** Goes to the episode before or after this one. Grey at the ends of the list. */
@Composable
fun EpisodeButton(next: Boolean, target: EpisodeRow?, onPlay: (Long) -> Unit, modifier: Modifier = Modifier) {
    IconButton({ target?.let { onPlay(it.id) } }, modifier.size(48.dp), enabled = target != null) {
        Icon(
            if (next) Icons.Rounded.SkipNext else Icons.Rounded.SkipPrevious,
            if (next) "Next episode" else "Previous episode", Modifier.size(30.dp),
        )
    }
}

@Composable
fun PlayButton(playing: Boolean, buffering: Boolean, size: Dp, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.tertiary)
            .clickable(role = Role.Button, onClickLabel = if (playing) "Pause" else "Play", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (buffering) CircularProgressIndicator(
            Modifier.size(size * 0.5f), color = MaterialTheme.colorScheme.onTertiary, strokeWidth = 3.dp,
        ) else Icon(
            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play",
            Modifier.size(size * 0.55f), tint = MaterialTheme.colorScheme.onTertiary,
        )
    }
}

/** Downloads on tap, and asks once for the permission that shows progress in the notifications. */
@Composable
fun rememberDownloadAction(model: AppModel): (EpisodeRow) -> Unit {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return { episode ->
        model.toggleDownload(episode)
        val starting = episode.downloadState == DownloadState.NONE
        if (starting && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** A plus that turns into a bookmark. Tapping again takes it off. */
@Composable
fun SaveButton(episode: EpisodeRow, onSave: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    IconButton({ onSave(!episode.saved) }, modifier) {
        if (episode.saved) Icon(Icons.Rounded.Bookmark, "Bookmarked. Tap to remove", tint = MaterialTheme.colorScheme.primary)
        else Icon(Icons.Rounded.Add, "Bookmark", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun DownloadButton(episode: EpisodeRow, progress: Float?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    if (episode.local) return
    IconButton(onClick, modifier) {
        when (episode.downloadState) {
            DownloadState.DONE -> Icon(Icons.Rounded.DownloadDone, "Downloaded. Tap to remove", tint = MaterialTheme.colorScheme.primary)
            DownloadState.FAILED -> Icon(Icons.Rounded.ErrorOutline, "Download failed. Tap to try again", tint = MaterialTheme.colorScheme.error)
            DownloadState.NONE -> Icon(Icons.Rounded.Download, "Download", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            DownloadState.QUEUED, DownloadState.DOWNLOADING -> {
                val label = Modifier.size(22.dp).semantics { contentDescription = "Downloading. Tap to cancel" }
                if (progress != null && progress > 0) {
                    CircularProgressIndicator({ progress }, label, strokeWidth = 3.dp)
                } else {
                    // Waiting for its turn or for Wi-Fi.
                    CircularProgressIndicator({ 0.08f }, label, strokeWidth = 3.dp, trackColor = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
    }
}

@Composable
fun EpisodeItem(
    episode: EpisodeRow, now: NowPlaying?, progress: Float?, showArtwork: Boolean, onOpen: () -> Unit, onPlay: () -> Unit,
    onDownload: () -> Unit, onNew: (Boolean) -> Unit, onSave: (Boolean) -> Unit, onPlayed: (Boolean) -> Unit,
) {
    val current = now?.episode?.id == episode.id
    val position = if (current) now.positionMs else episode.positionMs
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(
                    onClickLabel = "Show notes", onLongClickLabel = "More options", onLongClick = { menu = true }, onClick = onOpen,
                )
                .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showArtwork) {
                Artwork(episode.artworkUrl, episode.podcastTitle, Modifier.size(56.dp), 10.dp)
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    episode.title, Modifier.alpha(if (episode.played && !current) 0.55f else 1f),
                    style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (episode.played) PlayedMark(Modifier.padding(end = 8.dp))
                    Text(
                        episode.detail(position, sayPlayed = false), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!episode.played && position > 0 && episode.durationMs > 0) {
                    Spacer(Modifier.height(7.dp))
                    ProgressLine(position.toFloat() / episode.durationMs, Modifier.width(120.dp))
                }
            }
            DownloadButton(episode, progress, onDownload, Modifier.width(40.dp))
            SaveButton(episode, onSave, Modifier.width(40.dp))
            IconButton(onPlay) {
                val playing = current && now.playing
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(
                        if (current) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.surfaceContainerHighest,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play",
                        Modifier.size(22.dp),
                        tint = if (current) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        DropdownMenu(menu, { menu = false }, offset = DpOffset(20.dp, (-12).dp)) {
            DropdownMenuItem(
                { Text(if (episode.isNew) "Remove from New" else "Add to New") }, { menu = false; onNew(!episode.isNew) },
                leadingIcon = { Icon(Icons.Rounded.Inbox, null) },
            )
            DropdownMenuItem(
                { Text(if (episode.played) "Mark unplayed" else "Mark played") }, { menu = false; onPlayed(!episode.played) },
                leadingIcon = { Icon(if (episode.played) Icons.Rounded.RadioButtonUnchecked else Icons.Rounded.CheckCircle, null) },
            )
        }
    }
}

@Composable
fun PlayedMark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            "Played", Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(3.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(3.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.tertiary),
        )
    }
}

/** The coloured bar at the top of every screen. */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    CompositionLocalProvider(LocalContentColor provides onBarColor) {
        Row(
            Modifier.fillMaxWidth().background(barColor).heightIn(min = 60.dp).padding(start = if (onBack == null) 20.dp else 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            onBack?.let { IconButton(it) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } }
            Text(
                title, Modifier.weight(1f).padding(start = if (onBack == null) 0.dp else 4.dp), maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineMedium,
            )
            actions()
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier, actions: @Composable ColumnScope.() -> Unit = {}) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        actions()
    }
}
