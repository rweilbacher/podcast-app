package app.murmur.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.murmur.data.Repository
import app.murmur.net.Directory
import app.murmur.net.SearchResult
import app.murmur.net.Source

@Composable
fun SearchScreen(model: AppModel, onBack: () -> Unit) {
    val state by model.search.collectAsStateWithLifecycle()
    val chart by model.chart.collectAsStateWithLifecycle()
    val urls by model.subscribedUrls.collectAsStateWithLifecycle()
    val subscribed = remember(urls) { urls.mapTo(HashSet(), Directory::feedKey) }
    val keyboard = LocalSoftwareKeyboardController.current
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        model.loadChart()
        if (state.query.isEmpty()) field.requestFocus()
    }

    fun submit() {
        keyboard?.hide()
        if (Repository.looksLikeAddress(state.query)) model.openAddress(state.query) else model.runSearch()
    }

    Column(Modifier.fillMaxSize()) {
        IconButton(onBack, Modifier.padding(start = 8.dp, top = 4.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        ScreenTitle("Find a show")
        TextField(
            state.query, { model.search.value = state.copy(query = it, outcome = if (it.isBlank()) null else state.outcome) },
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).focusRequester(field), singleLine = true, shape = CircleShape,
            placeholder = { Text("Show name or feed address", maxLines = 1) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) IconButton({ model.search.value = SearchState(sources = state.sources) }) {
                    Icon(Icons.Rounded.Close, "Clear")
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { submit() },
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (source in Source.entries) {
                val on = source in state.sources
                FilterChip(
                    on,
                    {
                        // At least one directory stays on.
                        val next = if (on) state.sources - source else state.sources + source
                        if (next.isNotEmpty()) {
                            model.search.value = state.copy(sources = next)
                            if (state.outcome != null) model.runSearch()
                        }
                    },
                    { Text(source.label) },
                )
            }
        }
        if (state.running) LinearProgressIndicator(Modifier.fillMaxWidth())
        val outcome = state.outcome
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            if (outcome != null) {
                if (outcome.failed.isNotEmpty()) item {
                    Text(
                        "No answer from ${outcome.failed.joinToString { it.label }}.", Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (outcome.results.isEmpty() && !state.running) item {
                    EmptyState(Icons.Rounded.Search, "No shows found", "Try fewer words, or paste the show's feed address.")
                }
                items(outcome.results) { Result(it, Directory.feedKey(it.feedUrl!!) in subscribed, model) }
            } else if (chart.isNotEmpty()) {
                item { Text("Popular now", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge) }
                items(chart) { Result(it, false, model) }
            }
        }
    }
}

@Composable
private fun Result(result: SearchResult, subscribed: Boolean, model: AppModel) {
    Row(
        Modifier.fillMaxWidth().clickable { model.openResult(result) }.padding(start = 20.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(result.artworkUrl, result.title, Modifier.size(60.dp), 11.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(result.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (result.author.isNotBlank()) Text(
                result.author, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (subscribed) Icon(Icons.Rounded.Check, "Subscribed", Modifier.padding(12.dp), tint = MaterialTheme.colorScheme.primary)
        else FilledTonalIconButton({ model.subscribe(result) }) { Icon(Icons.Rounded.Add, "Subscribe to ${result.title}") }
    }
}
