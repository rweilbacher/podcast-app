package app.murmur.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    SHOWS("shows", "Shows", Icons.Rounded.GridView),
    NEW("new", "New", Icons.Rounded.Inbox),
    BOOKMARKS("bookmarks", "Bookmarks", Icons.Rounded.Bookmark),
    DOWNLOADS("downloads", "Downloads", Icons.Rounded.DownloadDone),
}

@Composable
fun AppUi(model: AppModel) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val now by model.nowPlaying.collectAsStateWithLifecycle()
    val playerOpen by model.playerOpen.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    var notesFor by rememberSaveable { mutableStateOf<Long?>(null) }
    val route = nav.currentBackStackEntryAsState().value?.destination?.route

    LaunchedEffect(Unit) { model.messages.collect { snackbar.showSnackbar(it, duration = if (it.length > 60) SnackbarDuration.Long else SnackbarDuration.Short) } }
    LaunchedEffect(Unit) {
        model.showsToOpen.collect {
            model.playerOpen.value = false
            nav.navigate("show/$it") { launchSingleTop = true }
        }
    }
    LaunchedEffect(Unit) {
        model.settingsToOpen.collect {
            model.playerOpen.value = false
            nav.navigate("settings") { launchSingleTop = true }
        }
    }
    fun go(tab: Tab) {
        // The first tab lies under everything else, search and open shows included.
        if (tab == Tab.SHOWS) nav.popBackStack(tab.route, inclusive = false, saveState = true)
        else nav.navigate(tab.route) {
            popUpTo(Tab.SHOWS.route) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { if (!playerOpen) SnackbarHost(snackbar) },
            bottomBar = {
                Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
                    now?.let { MiniPlayer(it, model) }
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        for (tab in Tab.entries) NavigationBarItem(
                            selected = route == tab.route, onClick = { go(tab) }, icon = { Icon(tab.icon, null) },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                            ),
                        )
                    }
                }
            },
        ) { padding ->
            NavHost(
                nav, Tab.SHOWS.route, Modifier.padding(padding).consumeWindowInsets(padding),
                enterTransition = { fadeIn() }, exitTransition = { fadeOut() },
            ) {
                val openShow: (Long) -> Unit = { nav.navigate("show/$it") }
                composable(Tab.SHOWS.route) {
                    ShowsScreen(model, openShow, { nav.navigate("search") }, { nav.navigate("settings") })
                }
                composable(Tab.NEW.route) { NewScreen(model) { notesFor = it } }
                composable(Tab.BOOKMARKS.route) { BookmarksScreen(model) { notesFor = it } }
                composable(Tab.DOWNLOADS.route) { DownloadsScreen(model) { notesFor = it } }
                composable("search") { SearchScreen(model) { nav.popBackStack() } }
                composable("show/{id}", listOf(navArgument("id") { type = NavType.LongType })) {
                    ShowScreen(model, it.arguments!!.getLong("id"), { nav.popBackStack() }) { id -> notesFor = id }
                }
                composable("settings") { SettingsScreen(model) { nav.popBackStack() } }
            }
        }

        Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(barColor))
        val view = LocalView.current
        val dark = isSystemInDarkTheme()
        // White clock and battery on the orange bar, dark ones on the light player.
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = playerOpen && !dark
        }

        AnimatedVisibility(playerOpen && now != null, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
            BackHandler { model.playerOpen.value = false }
            // Keeps the last episode on screen while sliding away.
            now?.let {
                PlayerScreen(it, model, snackbar, onShow = { id ->
                    model.playerOpen.value = false
                    nav.navigate("show/$id") { launchSingleTop = true }
                }) { model.playerOpen.value = false }
            }
        }

        busy?.let { label ->
            Surface(
                Modifier.align(Alignment.Center), shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 8.dp,
            ) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(14.dp))
                    Text(label, Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    notesFor?.let { id ->
        EpisodeSheet(model, id, onShow = {
            notesFor = null
            model.playerOpen.value = false
            nav.navigate("show/$it") { launchSingleTop = true }
        }) { notesFor = null }
    }
}

/** The title, and below it everything needed to steer playback without opening the player. */
@Composable
private fun MiniPlayer(now: NowPlaying, model: AppModel) {
    val back by model.settings.skipBackSec.flow.collectAsStateWithLifecycle()
    val forward by model.settings.skipForwardSec.flow.collectAsStateWithLifecycle()
    val open = { model.playerOpen.value = true }
    Column(Modifier.clickable(onClickLabel = "Open player", onClick = open)) {
        ProgressLine(if (now.durationMs > 0) now.positionMs.toFloat() / now.durationMs else 0f, Modifier.fillMaxWidth())
        Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 9.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            // On a narrow screen, or with a large display size, the buttons need the room.
            val roomy = LocalConfiguration.current.screenWidthDp >= 350
            if (roomy) Artwork(now.episode.artworkUrl, now.episode.podcastTitle, Modifier.size(60.dp), 11.dp)
            Column(Modifier.weight(1f).padding(start = if (roomy) 12.dp else 0.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        now.episode.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (now.durationMs > 0) Text(
                        "${length(now.durationMs - now.positionMs)} left", Modifier.padding(start = 10.dp), maxLines = 1,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                now.error?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EpisodeButton(false, now.previous, model.player::stepTo)
                    SkipButton(back, false, model.player::skipBack, open, Modifier.size(48.dp))
                    PlayButton(now.playing, now.buffering, 46.dp, model.player::toggle)
                    SkipButton(forward, true, model.player::skipForward, open, Modifier.size(48.dp))
                    EpisodeButton(true, now.next, model.player::stepTo)
                }
            }
        }
    }
}
