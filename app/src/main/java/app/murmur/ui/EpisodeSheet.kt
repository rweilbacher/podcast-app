package app.murmur.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.murmur.data.DownloadState
import app.murmur.data.EpisodeRow

private val tag = Regex("<[a-zA-Z/][^>]*>")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EpisodeSheet(model: AppModel, id: Long, onShow: (Long) -> Unit, onClose: () -> Unit) {
    val episode = remember(id) { model.repo.db.episodes().observe(id) }.collectAsStateWithLifecycle(null).value
    val notes by produceState("", id) { value = model.repo.db.episodes().notes(id).orEmpty() }
    val now by model.nowPlaying.collectAsStateWithLifecycle()
    val download = rememberDownloadAction(model)
    // Always the full height, so that notes arriving late can't move the sheet while it slides in.
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Box(Modifier.fillMaxSize()) {
            if (episode != null) Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "Open show") { onShow(episode.podcastId) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(episode.artworkUrl, episode.podcastTitle, Modifier.size(52.dp), 10.dp)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(episode.podcastTitle, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(episode.detail(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(episode.title, Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.headlineSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    val current = now?.episode?.id == id
                    if (!current) Button({ model.carryOn(episode); onClose() }) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                        Text(if (episode.inProgress) "Resume" else "Play", Modifier.padding(start = 6.dp))
                    }
                    if (!current && now != null) {
                        AssistChip({ model.playNext(id); onClose() }, { Text("Play next") })
                        AssistChip({ model.playLast(id); onClose() }, { Text("Play last") })
                    }
                    AssistChip({ model.setSaved(id, !episode.saved) }, { Text(if (episode.saved) "Remove bookmark" else "Bookmark") })
                    if (!episode.local) AssistChip({ download(episode) }, { Text(downloadLabel(episode)) })
                    AssistChip({ model.setPlayed(id, !episode.played) }, { Text(if (episode.played) "Mark unplayed" else "Mark played") })
                }
                val link = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
                val text = remember(notes, link) {
                    // Plain-text notes keep their line breaks, which HTML would swallow.
                    val html = if (tag.containsMatchIn(notes)) notes else notes.replace("\n", "<br>")
                    AnnotatedString.fromHtml(html.replace(Regex("<img[^>]*>"), ""), link)
                }
                SelectionContainer {
                    Text(text, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

private fun downloadLabel(episode: EpisodeRow) = when (episode.downloadState) {
    DownloadState.NONE -> if (episode.sizeBytes > 0) "Download, ${size(episode.sizeBytes)}" else "Download"
    DownloadState.FAILED -> "Retry download"
    DownloadState.DONE -> "Remove download"
    else -> "Cancel download"
}
