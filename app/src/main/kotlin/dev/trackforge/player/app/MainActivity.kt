package dev.trackforge.player.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.TabRow
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navigation
import androidx.navigation.NavDestination.Companion.hierarchy
import dagger.hilt.android.AndroidEntryPoint
import dev.trackforge.player.app.shortcuts.LauncherShortcuts
import dev.trackforge.player.app.ui.TrackForgeTheme
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.privacy.PrivacyController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import dev.trackforge.player.core.settings.LibraryTabs
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.feature.browse.AlbumsScreen
import dev.trackforge.player.feature.browse.ArtistsScreen
import dev.trackforge.player.feature.folders.FolderBrowseScreen
import dev.trackforge.player.feature.folders.MusicRootsScreen
import dev.trackforge.player.feature.folders.SetupFlow
import dev.trackforge.player.feature.folders.SetupScreen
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

    @Inject lateinit var playbackController: PlaybackController

    @Inject lateinit var libraryRepository: LibraryRepository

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
            // §5 R5-05 / R5-20: songs skipped at prepare (missing file, unavailable storage).
            LaunchedEffect(Unit) {
                playbackController.notices.collect { message ->
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                }
            }
            LaunchedEffect(shortcutId) {
                val id = shortcutId ?: return@LaunchedEffect
                launcherShortcuts.reportUsed(id)
                if (id != LauncherShortcuts.ID_SEARCH) {
                    launcherShortcuts.handle(id)
                    incomingShortcut.value = null
                }
            }
            TrackForgeTheme(settingsRepository) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TrackForgeNavHost(
                        settings = settingsRepository,
                        library = libraryRepository,
                        launchedFromShortcut = remember { shortcutId != null },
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

/** Stable primary destinations; player, queue and configuration open above the browse context. */
private enum class TopLevelDestination(val route: String, val label: String) {
    Library("library", "Library"),
    Artists("artists", "Artists"),
    Albums("albums", "Albums"),
    Songs("songs", "Songs"),
    Folders("folders", "Folders"),
    Playlists("playlists", "Playlists"),
    Queue("queue", "Queue"),
    Search("search", "Search"),
    MusicFolders("music-folders", "Music folders"),
    NowPlaying("nowplaying", "Now Playing"),
    Settings("settings", "Settings"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackForgeNavHost(
    settings: SettingsRepository,
    library: LibraryRepository,
    launchedFromShortcut: Boolean = false,
    openSearch: Boolean = false,
    onSearchOpened: () -> Unit = {},
) {
    val navController = rememberNavController()
    val tabsJson by settings.observeValue(SettingsKeys.LIBRARY_TABS).collectAsState(initial = "")
    val visible = remember(tabsJson) {
        LibraryTabs.libraryViews(LibraryTabs.parse(tabsJson)).mapNotNull { tab ->
            TopLevelDestination.entries.firstOrNull { it.route == tab.id }
        }
    }
    val fallbackRoute = visible.first().route
    var lastLibraryRoute by rememberSaveable { mutableStateOf(fallbackRoute) }
    val primary = listOf(TopLevelDestination.Library, TopLevelDestination.Folders,
        TopLevelDestination.Playlists, TopLevelDestination.Search)

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val onNowPlaying = currentRoute == TopLevelDestination.NowPlaying.route || currentRoute == "practice-player"
    val inLibrary = backStackEntry?.destination?.hierarchy?.any { it.route == "library" } == true
    LaunchedEffect(openSearch) {
        if (openSearch) {
            navController.navigate(TopLevelDestination.Search.route) {
                launchSingleTop = true
            }
            onSearchOpened()
        }
    }
    LaunchedEffect(currentRoute, visible) {
        if (inLibrary && currentRoute != null &&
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
        if (primary.any { it.route == route } || inLibrary) {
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

    fun open(route: String) { navController.navigate(route) { launchSingleTop = true } }
    fun close() { navController.popBackStack() }

    // §18.0 [R18.0-01] (BN-262): first launch with no enabled MAIN root opens Setup, once per
    // process (saved across configuration changes), decided from the database's first real
    // emission, and never over a launcher-shortcut intent.
    var setupChecked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (setupChecked || launchedFromShortcut) return@LaunchedEffect
        setupChecked = true
        val roots = library.observeRoots().first()
        val completed = settings.observeValue(SettingsKeys.SETUP_COMPLETED).first()
        if (SetupFlow.shouldAutoOpen(roots, completed)) {
            // The NavHost graph is set during composition; wait for its first entry before navigating.
            navController.currentBackStackEntryFlow.first()
            open(SETUP_ROUTE)
        }
    }
    val onAddMusic = { open(TopLevelDestination.MusicFolders.route) }

    val selectedRoute = if (onNowPlaying) lastLibraryRoute else currentRoute
    val selected = visible.indexOfFirst { it.route == selectedRoute }.coerceAtLeast(0)

    Scaffold(
        topBar = {
            if (!onNowPlaying && (inLibrary || primary.any { it.route == currentRoute })) {
                Column {
                    TopAppBar(
                        title = { Text(if (inLibrary) "Library" else primary.firstOrNull { it.route == currentRoute }?.label.orEmpty()) },
                        actions = {
                            IconButton(onClick = { open(TopLevelDestination.Queue.route) }) {
                                Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Queue")
                            }
                            IconButton(onClick = { open(TopLevelDestination.Settings.route) }) {
                                Icon(Icons.Filled.Settings, contentDescription = "Settings")
                            }
                        },
                    )
                    if (inLibrary) {
                        TabRow(selectedTabIndex = selected) {
                            visible.forEach { destination ->
                                Tab(selected = currentRoute == destination.route,
                                    onClick = { go(destination.route) }, text = { Text(destination.label) })
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (!onNowPlaying && (inLibrary || primary.any { it.route == currentRoute })) {
                Column {
                    MiniPlayerBar(
                        onExpand = { open(TopLevelDestination.NowPlaying.route) },
                        currentRoute = currentRoute,
                    )
                    NavigationBar {
                        primary.forEach { destination ->
                            NavigationBarItem(
                                selected = if (destination == TopLevelDestination.Library) inLibrary else currentRoute == destination.route,
                                onClick = { go(destination.route) },
                                icon = { Icon(when (destination) {
                                    TopLevelDestination.Library -> Icons.Filled.LibraryMusic
                                    TopLevelDestination.Folders -> Icons.Filled.Folder
                                    TopLevelDestination.Playlists -> Icons.AutoMirrored.Filled.PlaylistPlay
                                    else -> Icons.Filled.Search
                                }, contentDescription = null) },
                                label = { Text(destination.label) },
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = TopLevelDestination.Library.route,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            navigation(startDestination = fallbackRoute, route = TopLevelDestination.Library.route) {
                composable(TopLevelDestination.Artists.route) { ArtistsScreen(onAddMusic = onAddMusic) }
                composable(TopLevelDestination.Albums.route) { AlbumsScreen(onAddMusic = onAddMusic) }
                composable(TopLevelDestination.Songs.route) {
                    SongsScreen(onAddMusic = onAddMusic, onPractice = { open("practice-player") }, showSearch = false)
                }
            }
            composable(TopLevelDestination.Search.route) {
                SongsScreen(onAddMusic = onAddMusic, onPractice = { open("practice-player") }, focusSearch = true)
            }
            composable(TopLevelDestination.Folders.route) { FolderBrowseScreen(onManageFolders = onAddMusic) }
            composable(TopLevelDestination.MusicFolders.route) { MusicRootsScreen(onBack = ::close) }
            composable(TopLevelDestination.Playlists.route) { PlaylistsScreen() }
            composable(TopLevelDestination.Queue.route) { QueueScreen(onBack = ::close) }
            composable(TopLevelDestination.NowPlaying.route) {
                NowPlayingScreen(
                    onOpenContext = { route -> go(route) },
                    onMinimize = ::close,
                    onOpenQueue = { open(TopLevelDestination.Queue.route) },
                    onOpenEq = { open(EQ_ROUTE) },
                )
            }
            composable("practice-player") {
                NowPlayingScreen(
                    onOpenContext = { go(it) },
                    onMinimize = ::close,
                    openPractice = true,
                    onOpenQueue = { open(TopLevelDestination.Queue.route) },
                    onOpenEq = { open(EQ_ROUTE) },
                )
            }
            composable(TopLevelDestination.Settings.route) {
                SettingsScreen(onBack = ::close, onRunSetup = { open(SETUP_ROUTE) })
            }
            // §18.0 Setup flow, reopened from Settings → Library → Run setup again (BN-214).
            composable(SETUP_ROUTE) {
                SetupScreen(onExit = ::close, onOpenHealth = { open(LIBRARY_HEALTH_ROUTE) })
            }
            composable(LIBRARY_HEALTH_ROUTE) {
                SettingsScreen(onBack = ::close, initialEditorKey = "library.health")
            }
            // R18.4-07: the Now Playing secondary row's EQ button opens the band editor.
            composable(EQ_ROUTE) {
                SettingsScreen(onBack = ::close, initialEditorKey = "eq.bandEditor")
            }
        }
    }
}

private const val SETUP_ROUTE = "setup"
private const val LIBRARY_HEALTH_ROUTE = "settings/library-health"
private const val EQ_ROUTE = "settings/eq"
