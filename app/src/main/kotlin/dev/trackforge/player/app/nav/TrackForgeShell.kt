package dev.trackforge.player.app.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A Library view tab (Artists, Albums, Songs) in the order and visibility §19.8 sets. */
data class LibraryTab(val route: String, val label: String)

/**
 * The stateless navigation shell (§18.0a, §18.1). It holds no ViewModels and injects nothing, so
 * the Robolectric screenshot matrix and accessibility checks render it with stand-in panes
 * (§21.3 [R21.3-52], §18.9 [R18.9-07]).
 *
 * - [NavigationSuiteScaffold]: a bar on compact, a rail on medium/expanded, with the four primary
 *   destinations (§18.1 [R18.1-01]). Queue and Settings are top-bar actions (§18.1 [R18.1-04]).
 * - Overlay routes ([showChrome] false: Now Playing, Queue, Settings…) cover the shell; the
 *   bar/rail is hidden by `NavigationSuiteType.None`, never by moving [content] in the tree, so the
 *   NavHost and its saved state stay put.
 * - The mini-player sits under the content: directly above the bottom bar on compact, docked at
 *   the bottom of the content pane on medium/expanded, and hidden while the expanded layout's
 *   persistent Now Playing pane shows (§18.6 [R18.6-01], §18.0a [R18.0a-03]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackForgeShell(
    layout: ShellLayout,
    showChrome: Boolean,
    selected: PrimaryDestination?,
    onSelect: (PrimaryDestination) -> Unit,
    title: String,
    libraryTabs: List<LibraryTab>,
    selectedLibraryTab: String?,
    onSelectLibraryTab: (String) -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSettings: () -> Unit,
    miniPlayer: @Composable () -> Unit,
    nowPlayingPane: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val showPane = showChrome && layout.hasNowPlayingPane
    val showMiniPlayer = showChrome && !showPane
    NavigationSuiteScaffold(
        layoutType = if (showChrome) layout.navigationType else NavigationSuiteType.None,
        navigationSuiteItems = {
            PrimaryDestination.entries.forEach { destination ->
                item(
                    selected = destination == selected,
                    onClick = { onSelect(destination) },
                    icon = { Icon(destination.icon, contentDescription = null) },
                    // One line at any font scale: at 2.0 on a phone "Playlists" is a few dp wider than
                    // its slot, and a visible overflow reads better than a broken word.
                    label = { Text(destination.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Visible) },
                    modifier = Modifier.testTag("nav-${destination.route}"),
                )
            }
        },
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (showChrome) {
                    ShellTopBar(
                        title = title,
                        libraryTabs = libraryTabs,
                        selectedLibraryTab = selectedLibraryTab,
                        onSelectLibraryTab = onSelectLibraryTab,
                        onOpenQueue = onOpenQueue,
                        onOpenSettings = onOpenSettings,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        // The shell pads for the system bars (top bar above, bar or inset spacer
                        // below), so screens' own Scaffolds must not pad for them again. Overlay
                        // routes are full-screen and handle insets themselves.
                        .then(if (showChrome) Modifier.consumeWindowInsets(WindowInsets.systemBars) else Modifier),
                ) {
                    content()
                }
                if (showMiniPlayer) {
                    // MiniPlayerBar hides itself when nothing is current (§18.0 [R18.0-08]).
                    Box(modifier = Modifier.testTag(MINI_PLAYER_TAG)) { miniPlayer() }
                }
                if (showChrome && layout.usesRail) {
                    // The rail does not pad the content pane's bottom; the bottom bar does on compact.
                    Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)))
                }
            }
            if (showPane) {
                val paneWidth = nowPlayingPaneWidthDp(LocalConfiguration.current.screenWidthDp.toFloat())
                VerticalDivider()
                Box(modifier = Modifier.width(paneWidth.dp).fillMaxHeight().testTag(NOW_PLAYING_PANE_TAG)) {
                    nowPlayingPane()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShellTopBar(
    title: String,
    libraryTabs: List<LibraryTab>,
    selectedLibraryTab: String?,
    onSelectLibraryTab: (String) -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column {
        TopAppBar(
            title = { Text(title) },
            actions = {
                IconButton(onClick = onOpenQueue) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Queue")
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = "Settings")
                }
            },
        )
        if (libraryTabs.isNotEmpty()) {
            val index = libraryTabs.indexOfFirst { it.route == selectedLibraryTab }.coerceAtLeast(0)
            TabRow(selectedTabIndex = index) {
                libraryTabs.forEach { tab ->
                    Tab(
                        selected = tab.route == selectedLibraryTab,
                        onClick = { onSelectLibraryTab(tab.route) },
                        text = { Text(tab.label) },
                    )
                }
            }
        }
    }
}

const val MINI_PLAYER_TAG = "shell-mini-player"
const val NOW_PLAYING_PANE_TAG = "shell-now-playing-pane"
