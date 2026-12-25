package dev.trackforge.player.app.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navigation
import dev.trackforge.player.core.data.LibraryRepository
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
import dev.trackforge.player.feature.search.SearchScreen
import dev.trackforge.player.feature.settings.SettingsScreen
import dev.trackforge.player.feature.songs.SongsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Navigation operations of the shell, shared by [TrackForgeNavHost] and the Back-order tests.
 *
 * [go] switches primary destination or Library view: it pops to the graph's start (Library's first
 * view) with saved state, so each destination keeps its browse position and Back from any other
 * destination or view lands on Library's first view, then exits (§18.0b [R18.0b-04]).
 */
class ShellNavigator(private val navController: NavHostController) {
    fun go(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    /** Opens a covering route (Now Playing, Queue, Settings…) above the browse context. */
    fun open(route: String) {
        navController.navigate(route) { launchSingleTop = true }
    }

    /**
     * [open] for a coroutine that may run before the graph is set (that happens during
     * composition) or resume off the main thread, where navigating corrupts the back stack.
     */
    suspend fun openWhenReady(route: String) = withContext(Dispatchers.Main.immediate) {
        navController.currentBackStackEntryFlow.first()
        open(route)
    }

    fun close() {
        navController.popBackStack()
    }

    /**
     * Back from a non-start destination when nothing beneath it claims Back: clear the whole back
     * stack down to Library's first view, so the next Back exits (§18.0b [R18.0b-04]).
     */
    fun backToFirstView(firstViewRoute: String) {
        navController.navigate(firstViewRoute) {
            popUpTo(navController.graph.id)
            launchSingleTop = true
        }
    }
}

/**
 * The shell's own Back row (§18.0b [R18.0b-04]): from a non-start Library view or destination, go
 * to Library's first view. Compose it before the NavHost: screens' detail-pane handlers and the
 * NavHost's pop are registered later and so are dispatched first; this runs only when neither
 * claims the event (for example a destination restored as the only back-stack entry).
 */
@Composable
fun ShellBackHandler(currentRoute: String?, libraryFirstView: String, onGoToFirstView: () -> Unit) {
    val action = BackOrder.resolve(BackOrder.State(currentRoute, detailOpen = false, libraryFirstView = libraryFirstView))
    BackHandler(enabled = action == BackOrder.Action.GO_TO_LIBRARY_FIRST_VIEW, onBack = onGoToFirstView)
}

@Composable
fun TrackForgeNavHost(
    settings: SettingsRepository,
    library: LibraryRepository,
    launchedFromShortcut: Boolean = false,
    openSearch: Boolean = false,
    onSearchOpened: () -> Unit = {},
) {
    val navController = rememberNavController()
    val navigator = remember(navController) { ShellNavigator(navController) }
    val layout = currentShellLayout()
    val tabsJson by settings.observeValue(SettingsKeys.LIBRARY_TABS).collectAsState(initial = "")
    val visible = remember(tabsJson) {
        LibraryTabs.libraryViews(LibraryTabs.parse(tabsJson)).mapNotNull { tab ->
            TopLevelDestination.entries.firstOrNull { it.route == tab.id }
        }
    }
    val fallbackRoute = visible.first().route

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val inLibrary = backStackEntry?.destination?.hierarchy?.any { it.route == TopLevelDestination.Library.route } == true
    LaunchedEffect(openSearch) {
        if (openSearch) {
            navController.navigate(TopLevelDestination.Search.route) { launchSingleTop = true }
            onSearchOpened()
        }
    }
    LaunchedEffect(currentRoute, visible) {
        if (inLibrary && currentRoute != null && visible.none { it.route == currentRoute }) {
            navigator.go(fallbackRoute)
        }
    }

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
            navigator.openWhenReady(SETUP_ROUTE)
        }
    }
    val onAddMusic = { navigator.open(TopLevelDestination.MusicFolders.route) }

    val selected = when {
        inLibrary -> PrimaryDestination.Library
        else -> PrimaryDestination.entries.firstOrNull { it.route == currentRoute }
    }
    val showChrome = backStackEntry != null && !isOverlayRoute(currentRoute)

    ShellBackHandler(currentRoute = currentRoute, libraryFirstView = fallbackRoute) { navigator.backToFirstView(fallbackRoute) }

    TrackForgeShell(
        layout = layout,
        showChrome = showChrome,
        selected = selected,
        onSelect = { navigator.go(it.route) },
        title = if (inLibrary) "Library" else selected?.label.orEmpty(),
        libraryTabs = if (inLibrary) visible.map { LibraryTab(it.route, it.label) } else emptyList(),
        selectedLibraryTab = currentRoute,
        onSelectLibraryTab = navigator::go,
        onOpenQueue = { navigator.open(TopLevelDestination.Queue.route) },
        onOpenSettings = { navigator.open(TopLevelDestination.Settings.route) },
        miniPlayer = {
            MiniPlayerBar(
                onExpand = { navigator.open(TopLevelDestination.NowPlaying.route) },
                currentRoute = currentRoute,
            )
        },
        nowPlayingPane = {
            NowPlayingQueuePane(
                onOpenContext = navigator::go,
                onOpenEq = { navigator.open(EQ_ROUTE) },
                onManageFolders = { navigator.open(TopLevelDestination.MusicFolders.route) },
            )
        },
    ) {
        NavHost(
            navController = navController,
            startDestination = TopLevelDestination.Library.route,
            modifier = Modifier.fillMaxSize(),
        ) {
            navigation(startDestination = fallbackRoute, route = TopLevelDestination.Library.route) {
                composable(TopLevelDestination.Artists.route) { ArtistsScreen(onAddMusic = onAddMusic) }
                composable(TopLevelDestination.Albums.route) { AlbumsScreen(onAddMusic = onAddMusic) }
                composable(TopLevelDestination.Songs.route) {
                    SongsScreen(onAddMusic = onAddMusic, onPractice = { navigator.open(PRACTICE_ROUTE) }, showSearch = false)
                }
            }
            // §18.1 [R18.1-01]: Search is its own route and module.
            composable(TopLevelDestination.Search.route) {
                SearchScreen(onAddMusic = onAddMusic, onPractice = { navigator.open(PRACTICE_ROUTE) })
            }
            composable(TopLevelDestination.Folders.route) { FolderBrowseScreen(onManageFolders = onAddMusic) }
            composable(TopLevelDestination.MusicFolders.route) { MusicRootsScreen(onBack = navigator::close) }
            composable(TopLevelDestination.Playlists.route) { PlaylistsScreen() }
            composable(TopLevelDestination.Queue.route) { QueueScreen(onBack = navigator::close) }
            composable(TopLevelDestination.NowPlaying.route) {
                NowPlayingScreen(
                    onOpenContext = { route -> navigator.go(route) },
                    onMinimize = navigator::close,
                    onOpenQueue = { navigator.open(TopLevelDestination.Queue.route) },
                    onOpenEq = { navigator.open(EQ_ROUTE) },
                    onManageFolders = { navigator.open(TopLevelDestination.MusicFolders.route) },
                )
            }
            composable(PRACTICE_ROUTE) {
                NowPlayingScreen(
                    onOpenContext = { navigator.go(it) },
                    onMinimize = navigator::close,
                    openPractice = true,
                    onOpenQueue = { navigator.open(TopLevelDestination.Queue.route) },
                    onOpenEq = { navigator.open(EQ_ROUTE) },
                    onManageFolders = { navigator.open(TopLevelDestination.MusicFolders.route) },
                )
            }
            composable(TopLevelDestination.Settings.route) {
                SettingsScreen(onBack = navigator::close, onRunSetup = { navigator.open(SETUP_ROUTE) })
            }
            // §18.0 Setup flow, reopened from Settings → Library → Run setup again (BN-214).
            composable(SETUP_ROUTE) {
                SetupScreen(onExit = navigator::close, onOpenHealth = { navigator.open(LIBRARY_HEALTH_ROUTE) })
            }
            composable(LIBRARY_HEALTH_ROUTE) {
                SettingsScreen(onBack = navigator::close, initialEditorKey = "library.health")
            }
            // R18.4-07: the Now Playing secondary row's EQ button opens the band editor.
            composable(EQ_ROUTE) {
                SettingsScreen(onBack = navigator::close, initialEditorKey = "eq.bandEditor")
            }
        }
    }
}
