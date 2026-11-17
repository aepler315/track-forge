package dev.trackforge.player.app.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.graphics.vector.ImageVector

/** Routes. Player, queue and configuration open above the browse context (§18.1 [R18.1-04]). */
enum class TopLevelDestination(val route: String, val label: String) {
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

/**
 * The four stable primary destinations (§18.1 [R18.1-01], ratified v1.1): Library · Folders ·
 * Playlists · Search. Queue and Settings are toolbar actions, never primary destinations
 * (§18.1 [R18.1-04]). Folders browses music; Music folders (source configuration) is a separate
 * route opened from Folders or Settings (§18.1 [R18.1-05]).
 */
enum class PrimaryDestination(val route: String, val label: String, val icon: ImageVector) {
    Library(TopLevelDestination.Library.route, "Library", Icons.Filled.LibraryMusic),
    Folders(TopLevelDestination.Folders.route, "Folders", Icons.Filled.Folder),
    Playlists(TopLevelDestination.Playlists.route, "Playlists", Icons.AutoMirrored.Filled.PlaylistPlay),
    Search(TopLevelDestination.Search.route, "Search", Icons.Filled.Search),
}

const val PRACTICE_ROUTE = "practice-player"
const val SETUP_ROUTE = "setup"
const val LIBRARY_HEALTH_ROUTE = "settings/library-health"
const val EQ_ROUTE = "settings/eq"

/**
 * Routes that cover the browse shell (no bar/rail, no top bar, no mini-player, no NP pane): Now
 * Playing and Practice, Queue, Settings and its editors, Setup and Music folders.
 */
fun isOverlayRoute(route: String?): Boolean = route != null &&
    route !in PrimaryDestination.entries.map { it.route } &&
    route !in LIBRARY_VIEW_ROUTES

/** The Library views (§18.1 [R18.1-02]); which are visible and in what order comes from settings. */
val LIBRARY_VIEW_ROUTES: Set<String> = setOf(
    TopLevelDestination.Artists.route,
    TopLevelDestination.Albums.route,
    TopLevelDestination.Songs.route,
)
