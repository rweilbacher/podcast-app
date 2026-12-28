package app.murmur.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.murmur.data.EpisodeRow
import app.murmur.data.PodcastWithCount
import app.murmur.data.Repository
import app.murmur.download.Downloads

class AddActions(val files: () -> Unit, val folder: () -> Unit, val import: () -> Unit)

@Composable
fun rememberAddActions(model: AppModel): AddActions {
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { model.addFiles(it) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? -> uri?.let(model::addFolder) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let(model::importFile) }
    return AddActions(
        { files.launch(arrayOf("audio/*", "application/ogg", "video/mp4")) }, { folder.launch(null) },
        // Phones rarely know the types of OPML files and backups, so every file is offered.
        { import.launch(arrayOf("*/*")) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowsScreen(model: AppModel, onShow: (Long) -> Unit, onSearch: () -> Unit, onSettings: () -> Unit) {
    val library by model.library.collectAsStateWithLifecycle()
    val continuing by model.inProgress.collectAsStateWithLifecycle()
    val refreshing by model.refreshing.collectAsStateWithLifecycle()
    val add = rememberAddActions(model)
    var menu by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf(false) }
    val shows = library ?: return

    Column(Modifier.fillMaxSize()) {
        TopBar("Shows") {
            Box {
                IconButton({ menu = true }) { Icon(Icons.Rounded.Add, "Add") }
                DropdownMenu(menu, { menu = false }) {
                    @Composable
                    fun entry(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, action: () -> Unit) =
                        DropdownMenuItem({ Text(label) }, { menu = false; action() }, leadingIcon = { Icon(icon, null) })
                    entry("Search for a show", Icons.Rounded.Search, onSearch)
                    entry("Audio files", Icons.Rounded.AudioFile, add.files)
                    entry("Folder of audio", Icons.Rounded.CreateNewFolder, add.folder)
                    entry("Feed or audio address", Icons.Rounded.Link) { address = true }
                    entry("Import from another app", Icons.Rounded.FileOpen, add.import)
                }
            }
            IconButton(onSettings) { Icon(Icons.Rounded.Settings, "Settings") }
        }
        PullToRefreshBox(refreshing, { model.refreshAll() }, Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                GridCells.Adaptive(104.dp), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (continuing.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { ContinueRow(continuing, model) }
                if (shows.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState(
                        Icons.Rounded.GraphicEq, "Nothing here yet",
                        "Search for a show, or bring yours over. From Podcast Addict, import a backup file to keep what you've played. From other apps, use an OPML file.",
                    ) {
                        Button(onSearch) { Text("Find a show") }
                        TextButton(add.import) { Text("Import from another app") }
                        TextButton(add.files) { Text("Add audio files") }
                    }
                }
                items(shows, key = { it.podcast.id }) { ShowTile(it) { onShow(it.podcast.id) } }
            }
        }
    }
    if (address) AddressDialog({ address = false }) { model.openAddress(it) }
}

@Composable
private fun ShowTile(show: PodcastWithCount, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)).clickable(onClick = onClick)) {
        Artwork(show.podcast.artworkUrl, show.podcast.title, Modifier.fillMaxWidth().aspectRatio(1f), 14.dp)
        Spacer(Modifier.height(7.dp))
        Text(show.podcast.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            if (show.unplayed == 0) "All played" else "${show.unplayed} unplayed", maxLines = 1,
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ContinueRow(episodes: List<EpisodeRow>, model: AppModel) {
    val now by model.nowPlaying.collectAsStateWithLifecycle()
    Column {
        Text("Continue", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 10.dp))
        LazyRow(
            Modifier.edgeToEdge(20.dp),
            contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(episodes, key = { it.id }) { episode ->
                val current = now?.episode?.id == episode.id
                val position = if (current) now!!.positionMs else episode.positionMs
                var menu by remember { mutableStateOf(false) }
                Surface(Modifier.width(264.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(
                        Modifier.combinedClickable(
                            onClickLabel = "Play", onLongClickLabel = "More options", onLongClick = { menu = true },
                            onClick = { model.carryOn(episode) },
                        ).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(episode.artworkUrl, episode.podcastTitle, Modifier.size(64.dp), 12.dp)
                        Column(Modifier.padding(start = 12.dp, end = 4.dp)) {
                            Text(
                                episode.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, minLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(8.dp))
                            if (episode.durationMs > 0) ProgressLine(position.toFloat() / episode.durationMs, Modifier.fillMaxWidth())
                        }
                    }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(
                            { Text("Remove from Continue") }, { menu = false; model.setAside(episode.id) },
                            leadingIcon = { Icon(Icons.Rounded.Close, null) },
                        )
                        DropdownMenuItem(
                            { Text("Mark played") }, { menu = false; model.setPlayed(episode.id, true) },
                            leadingIcon = { Icon(Icons.Rounded.CheckCircle, null) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AddressDialog(onClose: () -> Unit, onOpen: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onClose, title = { Text("Feed or audio address") },
        text = {
            OutlinedTextField(
                text, { text = it }, singleLine = true, placeholder = { Text("https://example.com/feed.xml") },
                supportingText = { Text("RSS feeds, Apple Podcasts links and links to audio files all work.") },
            )
        },
        confirmButton = {
            TextButton({ onClose(); onOpen(text) }, enabled = Repository.looksLikeAddress(text)) { Text("Open") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewScreen(model: AppModel, onNotes: (Long) -> Unit) {
    val episodes = model.latest.collectAsStateWithLifecycle().value ?: return
    val refreshing by model.refreshing.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        TopBar("New")
        PullToRefreshBox(refreshing, { model.refreshAll() }, Modifier.fillMaxSize()) {
            EpisodeList(model, episodes, "latest", onNotes) {
                EmptyState(Icons.Rounded.Inbox, "Nothing new yet", "Episodes that come out after you subscribe to a show appear here. To add an older one, hold it on the show's page.")
            }
        }
    }
}

/** The episodes to hear next from all shows, in the order they were added. */
@Composable
fun BookmarksScreen(model: AppModel, onNotes: (Long) -> Unit) {
    val episodes = model.saved.collectAsStateWithLifecycle().value ?: return
    Column(Modifier.fillMaxSize()) {
        TopBar("Bookmarks") {
            Text("${episodes.size} of ${Repository.MAX_SAVED}", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.titleSmall)
        }
        EpisodeList(model, episodes, "saved", onNotes) {
            EmptyState(
                Icons.Rounded.BookmarkBorder, "No bookmarks yet",
                "Tap the plus next to an episode you want to hear. There is room for ${Repository.MAX_SAVED}, and an episode makes room again once you've played it.",
            )
        }
    }
}

@Composable
fun DownloadsScreen(model: AppModel, onNotes: (Long) -> Unit) {
    val episodes = model.downloads.collectAsStateWithLifecycle().value ?: return
    val bytes = episodes.filter { it.downloaded }.sumOf { it.sizeBytes }
    Column(Modifier.fillMaxSize()) {
        TopBar("Downloads") {
            if (bytes > 0) Text(size(bytes), Modifier.padding(end = 12.dp), style = MaterialTheme.typography.titleSmall)
        }
        EpisodeList(model, episodes, "downloads", onNotes) {
            EmptyState(
                Icons.Rounded.DownloadDone, "Nothing downloaded",
                "Tap the arrow next to an episode to keep it on your phone and listen offline.",
            )
        }
    }
}

@Composable
private fun EpisodeList(
    model: AppModel, episodes: List<EpisodeRow>, source: String, onNotes: (Long) -> Unit, empty: @Composable () -> Unit,
) {
    val now by model.nowPlaying.collectAsStateWithLifecycle()
    val progress by Downloads.progress.collectAsStateWithLifecycle()
    val download = rememberDownloadAction(model)
    val scroll = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), scroll, contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
            if (episodes.isEmpty()) item { empty() }
            items(episodes, key = { it.id }) { episode ->
                EpisodeItem(
                    episode, now, progress[episode.id], true, { onNotes(episode.id) },
                    { model.player.play(episode.id, episodes, source) }, { download(episode) }, { model.setNew(episode.id, it) },
                    { model.setSaved(episode.id, it) }, { model.setPlayed(episode.id, it) },
                )
            }
        }
        FastScroll(scroll, episodes)
    }
}
