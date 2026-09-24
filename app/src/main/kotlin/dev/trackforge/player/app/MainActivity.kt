package dev.trackforge.player.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import dev.trackforge.player.app.shortcuts.LauncherShortcuts
import dev.trackforge.player.core.data.privacy.PrivacyController
import kotlinx.coroutines.flow.MutableStateFlow
import dev.trackforge.player.core.settings.LibraryTabs
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.feature.browse.AlbumsScreen
import dev.trackforge.player.feature.browse.ArtistsScreen
import dev.trackforge.player.feature.folders.RootsScreen
import dev.trackforge.player.feature.nowplaying.MiniPlayerBar
import dev.trackforge.player.feature.nowplaying.NowPlayingScreen
import dev.trackforge.player.feature.playlists.PlaylistsScreen
import dev.trackforge.player.feature.queue.QueueScreen
import dev.trackforge.player.feature.settings.SettingsScreen
import dev.trackforge.player.feature.songs.SongsScreen
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var settingsRepository: SettingsRepository

    @Inject lateinit var privacyController: PrivacyController

    @Inject lateinit var launcherShortcuts: LauncherShortcuts

    private val incomingShortcut = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingShortcut.value = intent.shortcutId()
        setContent {
            val privacy by privacyController.state.collectAsState()
            val shortcutId by incomingShortcut.collectAsState()
            SideEffect {
                if (privacy.hideInRecents) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            LaunchedEffect(shortcutId) {
                val id = shortcutId ?: return@LaunchedEffect
                if (id != LauncherShortcuts.ID_SEARCH) {
                    launcherShortcuts.handle(id)
                    incomingShortcut.value = null
                }
            }
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TrackForgeNavHost(
                        settings = settingsRepository,
                        openSearch = shortcutId == LauncherShortcuts.ID_SEARCH,
                        onSearchOpened = { incomingShortcut.value = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingShortcut.value = intent.shortcutId()
    }
}

private fun Intent.shortcutId(): String? =
    getStringExtra(LauncherShortcuts.EXTRA_ID)?.takeIf { it.isNotBlank() }

/** §18.1 library tab strip (Artists · Albums · Songs · Folders · Playlists · Queue) plus Settings. NP is a sheet, not a tab. */
private enum class TopLevelDestination(val route: String, val label: String, val inTabStrip: Boolean = true) {
    Artists("artists", "Artists"),
    Albums("albums", "Albums"),
    Songs("songs", "Songs"),
    Folders("folders", "Folders"),
    Playlists("playlists", "Playlists"),
    Queue("queue", "Queue"),
    NowPlaying("nowplaying", "Now Playing", inTabStrip = false),
    Settings("settings", "Settings"),
}

@Composable
private fun TrackForgeNavHost(
    settings: SettingsRepository,
    openSearch: Boolean = false,
    onSearchOpened: () -> Unit = {},
) {
    val navController = rememberNavController()
    val tabsJson by settings.observeValue(SettingsKeys.LIBRARY_TABS).collectAsState(initial = "")
    val visible = remember(tabsJson) {
        val library = LibraryTabs.parse(tabsJson).filter { it.enabled }.mapNotNull { tab ->
            TopLevelDestination.entries.firstOrNull { it.route == tab.id }
        }
        library + TopLevelDestination.entries.filter { extra ->
            extra.inTabStrip && library.none { it.route == extra.route }
        }
    }
    val fallbackRoute = visible.firstOrNull {
        it != TopLevelDestination.Settings
    }?.route ?: TopLevelDestination.Artists.route
    var lastLibraryRoute by remember { mutableStateOf(fallbackRoute) }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val onNowPlaying = currentRoute == TopLevelDestination.NowPlaying.route
    LaunchedEffect(openSearch) {
        if (openSearch) {
            navController.navigate(TopLevelDestination.Songs.route) {
                launchSingleTop = true
            }
            onSearchOpened()
        }
    }
    LaunchedEffect(currentRoute, visible) {
        if (currentRoute != null &&
            currentRoute != TopLevelDestination.NowPlaying.route &&
            visible.none { it.route == currentRoute }
        ) {
            navController.navigate(fallbackRoute) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }
    LaunchedEffect(currentRoute) {
        val route = currentRoute ?: return@LaunchedEffect
        if (visible.any { it.route == route && it != TopLevelDestination.Settings }) {
            lastLibraryRoute = route
        }
    }

    fun go(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val selectedRoute = if (onNowPlaying) lastLibraryRoute else currentRoute
    val selected = visible.indexOfFirst { it.route == selectedRoute }.coerceAtLeast(0)

    Scaffold(
        bottomBar = {
            if (!onNowPlaying) {
                Column {
                    MiniPlayerBar(
                        onExpand = { go(TopLevelDestination.NowPlaying.route) },
                        currentRoute = currentRoute,
                    )
                    ScrollableTabRow(selectedTabIndex = selected) {
                        visible.forEach { destination ->
                            Tab(
                                selected = selectedRoute == destination.route,
                                onClick = { go(destination.route) },
                                text = { Text(destination.label) },
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = TopLevelDestination.Artists.route,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            composable(TopLevelDestination.Artists.route) { ArtistsScreen() }
            composable(TopLevelDestination.Albums.route) { AlbumsScreen() }
            composable(TopLevelDestination.Songs.route) { SongsScreen() }
            composable(TopLevelDestination.Folders.route) { RootsScreen() }
            composable(TopLevelDestination.Playlists.route) { PlaylistsScreen() }
            composable(TopLevelDestination.Queue.route) { QueueScreen() }
            composable(TopLevelDestination.NowPlaying.route) {
                NowPlayingScreen(
                    onOpenContext = { route -> go(route) },
                    onMinimize = { go(lastLibraryRoute) },
                )
            }
            composable(TopLevelDestination.Settings.route) { SettingsScreen() }
        }
    }
}
