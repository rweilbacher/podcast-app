package app.murmur.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.murmur.data.Direction
import app.murmur.data.EpisodeRow
import app.murmur.data.Podcast
import app.murmur.data.inOrder
import app.murmur.data.showSource
import app.murmur.download.Downloads

private enum class Filter(val label: String) { ALL("All"), UNPLAYED("Unplayed"), DOWNLOADED("Downloaded") }

@Composable
fun ShowScreen(model: AppModel, id: Long, onBack: () -> Unit, onNotes: (Long) -> Unit) {
    val show = remember(id) { model.repo.db.podcasts().observe(id) }.collectAsStateWithLifecycle(null).value ?: return
    val all = remember(id) { model.repo.db.episodes().ofPodcast(id) }.collectAsStateWithLifecycle(null).value
    val now by model.nowPlaying.collectAsStateWithLifecycle()
    val progress by Downloads.progress.collectAsStateWithLifecycle()
    val download = rememberDownloadAction(model)
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    val episodes = remember(all, filter, show.oldestFirst) {
        inOrder(all.orEmpty(), show.oldestFirst).filter {
            when (filter) {
                Filter.ALL -> true
                Filter.UNPLAYED -> !it.played
                Filter.DOWNLOADED -> it.downloaded
            }
        }
    }

    val scroll = rememberLazyListState()
    // The name moves into the bar once the header with it has gone.
    val named by remember { derivedStateOf { scroll.firstVisibleItemIndex > 0 } }

    Column(Modifier.fillMaxSize()) {
        TopBar(if (named) show.title else "", onBack) { ShowMenu(model, show, all.orEmpty(), onBack) }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), scroll, contentPadding = PaddingValues(bottom = 24.dp)) {
                item { Header(model, show) }
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (option in Filter.entries) {
                            if (show.isLocal && option == Filter.DOWNLOADED) continue
                            FilterChip(filter == option, { filter = option }, { Text(option.label) })
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton({ model.setOldestFirst(id, !show.oldestFirst) }) {
                            Icon(Icons.Rounded.SwapVert, if (show.oldestFirst) "Sorted oldest first" else "Sorted newest first")
                        }
                    }
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val down = show.direction == Direction.DOWN
                            Text(if (down) "Playing down the list" else "Playing up the list", style = MaterialTheme.typography.titleSmall)
                            if (!show.isLocal) Text(
                                if (down != show.oldestFirst) "Older episodes come next" else "Newer episodes come next",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DirectionSwitch(show.direction, { model.setDirection(id, it) })
                    }
                }
                if (all != null && episodes.isEmpty()) item {
                    Text(
                        if (all.isEmpty()) "This show has no episodes." else "No ${filter.label.lowercase()} episodes.",
                        Modifier.padding(horizontal = 20.dp, vertical = 32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(episodes, key = { it.id }) { episode ->
                    EpisodeItem(
                        episode, now, progress[episode.id], false, { onNotes(episode.id) },
                        {
                            val source = showSource(id, show.oldestFirst, downloadsOnly = filter == Filter.DOWNLOADED)
                            model.player.play(episode.id, episodes, source, show.direction)
                        },
                        { download(episode) }, { model.setNew(episode.id, it) }, { model.setSaved(episode.id, it) }, { model.setPlayed(episode.id, it) },
                    )
                }
            }
            FastScroll(scroll, episodes, before = 2)
        }
    }
}

@Composable
private fun ShowMenu(model: AppModel, show: Podcast, episodes: List<EpisodeRow>, onBack: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
        DropdownMenu(menu, { menu = false }) {
            if (show.subscribed && !show.isLocal) DropdownMenuItem(
                { Text("Download new episodes") }, { model.setAutoDownload(show.id, !show.autoDownload) },
                trailingIcon = { if (show.autoDownload) Icon(Icons.Rounded.Check, "On") },
            )
            for (played in listOf(true, false)) {
                val ids = episodes.filter { it.played != played }.map { it.id }
                DropdownMenuItem(
                    { Text(if (played) "Mark all as played" else "Mark all as unplayed") },
                    { menu = false; model.markAll(ids, played) }, enabled = ids.isNotEmpty(),
                )
            }
            if (show.subscribed) DropdownMenuItem(
                { Text(if (show.isLocal) "Remove from the app" else "Unsubscribe") },
                {
                    menu = false
                    model.setSubscribed(show, false)
                    onBack()
                },
            )
        }
    }
}

@Composable
private fun Header(model: AppModel, show: Podcast) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(show.artworkUrl, show.title, Modifier.size(116.dp), 18.dp)
            Spacer(Modifier.width(18.dp))
            Column {
                Text(show.title, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (show.author.isNotBlank()) Text(
                    show.author, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!show.isLocal) {
                    Spacer(Modifier.height(8.dp))
                    if (show.subscribed) FilledTonalButton({ model.setSubscribed(show, false) }) {
                        Icon(Icons.Rounded.Check, null, Modifier.size(18.dp))
                        Text("Subscribed", Modifier.padding(start = 6.dp))
                    } else Button({ model.setSubscribed(show, true) }) { Text("Subscribe") }
                }
            }
        }
        val description = remember(show.description) { plain(show.description) }
        if (description.isNotEmpty()) Text(
            description,
            Modifier.clickable { expanded = !expanded }.padding(horizontal = 20.dp, vertical = 14.dp).animateContentSize(),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
        ) else Spacer(Modifier.height(10.dp))
    }
}
