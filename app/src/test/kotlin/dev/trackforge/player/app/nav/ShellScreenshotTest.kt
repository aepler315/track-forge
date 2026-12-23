package dev.trackforge.player.app.nav

import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.testing.ScreenshotMatrix
import dev.trackforge.player.core.testing.ScreenshotSpec
import dev.trackforge.player.core.testing.ScreenshotSpecRule
import dev.trackforge.player.core.testing.WindowWidth
import dev.trackforge.player.core.testing.assertAccessibilityChecks
import dev.trackforge.player.core.testing.captureScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The shell's screenshot matrix and accessibility checks (§21.3 [R21.3-52], §18.9 [R18.9-07]):
 * compact / medium / expanded x fontScale 1.0 / 2.0 x light / dark, rendered with stand-in panes.
 *
 * Each cell also asserts the layout contract: a bottom bar on compact and a rail on medium and
 * expanded with the four destinations (§18.1 [R18.1-01]); Queue and Settings as top-bar actions
 * (§18.1 [R18.1-04]); the mini-player docked under the content and hidden while the expanded
 * Now Playing pane shows (§18.6 [R18.6-01], §18.0a [R18.0a-02], [R18.0a-03]).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShellScreenshotTest(private val spec: ScreenshotSpec) {

    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ScreenshotSpecRule(spec)).around(compose)

    private val layout = when (spec.width) {
        WindowWidth.COMPACT -> ShellLayout.COMPACT
        WindowWidth.MEDIUM -> ShellLayout.MEDIUM
        WindowWidth.EXPANDED -> ShellLayout.EXPANDED
    }

    @Test
    fun shell() {
        var windowWidthDp = 0
        var windowHeightPx = 0f
        var density = 1f
        compose.setContent {
            windowWidthDp = LocalConfiguration.current.screenWidthDp
            density = LocalDensity.current.density
            windowHeightPx = LocalConfiguration.current.screenHeightDp * density
            ShellUnderTest(layout)
        }
        // The qualifiers produce the window size class the cell is named after.
        assertThat(ShellLayout.forWidthDp(windowWidthDp.toFloat())).isEqualTo(layout)

        PrimaryDestination.entries.forEach { compose.onNodeWithTag("nav-${it.route}").assertExists() }
        compose.onNodeWithContentDescription("Queue").assertExists()
        compose.onNodeWithContentDescription("Settings").assertExists()
        val navItem = compose.onNodeWithTag("nav-library").fetchSemanticsNode().boundsInRoot
        if (layout.usesRail) {
            // Rail: the destinations sit at the start edge, in the upper part of the window.
            assertThat(navItem.left / density).isLessThan(100f)
            assertThat(navItem.top).isLessThan(windowHeightPx / 2)
        } else {
            // Bar: the destinations sit along the bottom.
            assertThat(navItem.top).isGreaterThan(windowHeightPx / 2)
        }
        if (layout.hasNowPlayingPane) {
            compose.onNodeWithTag(NOW_PLAYING_PANE_TAG).assertExists()
            compose.onNodeWithTag(MINI_PLAYER_TAG).assertDoesNotExist()
        } else {
            compose.onNodeWithTag(NOW_PLAYING_PANE_TAG).assertDoesNotExist()
            val mini = compose.onNodeWithTag(MINI_PLAYER_TAG).fetchSemanticsNode().boundsInRoot
            if (!layout.usesRail) {
                // Compact: directly above the bottom bar.
                assertThat(mini.bottom).isAtMost(navItem.top + 1f)
            }
        }

        compose.captureScreen("shell/${spec.cellName}")
        compose.assertAccessibilityChecks()
    }

    @Test
    fun overlayRouteHidesTheChrome() {
        compose.setContent { ShellUnderTest(layout, showChrome = false) }
        compose.onNodeWithTag("nav-library").assertDoesNotExist()
        compose.onNodeWithTag(MINI_PLAYER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(NOW_PLAYING_PANE_TAG).assertDoesNotExist()
        compose.onNodeWithText("Content row 1").assertExists()
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cells(): List<Array<Any>> = ScreenshotMatrix.all.map { arrayOf(it) }
    }
}

@Composable
private fun ShellUnderTest(layout: ShellLayout, showChrome: Boolean = true) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Surface(modifier = Modifier.fillMaxSize()) {
            TrackForgeShell(
                layout = layout,
                showChrome = showChrome,
                selected = PrimaryDestination.Library,
                onSelect = {},
                title = "Library",
                libraryTabs = listOf(
                    LibraryTab("artists", "Artists"),
                    LibraryTab("albums", "Albums"),
                    LibraryTab("songs", "Songs"),
                ),
                selectedLibraryTab = "artists",
                onSelectLibraryTab = {},
                onOpenQueue = {},
                onOpenSettings = {},
                miniPlayer = { FakeMiniPlayer() },
                nowPlayingPane = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Now Playing pane") }
                },
            ) {
                LazyColumn(Modifier.fillMaxSize()) {
                    items((1..12).toList()) { n ->
                        ListItem(
                            headlineContent = { Text("Content row $n") },
                            supportingContent = { Text("Artist $n") },
                            modifier = Modifier.clickable {},
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FakeMiniPlayer() {
    Surface(tonalElevation = 3.dp) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Song title — Artist", modifier = Modifier.weight(1f))
            IconButton(onClick = {}) { Icon(Icons.Filled.PlayArrow, contentDescription = "Play") }
        }
    }
}
