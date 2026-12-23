package dev.trackforge.player.app.nav

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.trackforge.player.core.testing.RegisterComponentActivityRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * §18.0a [R18.0a-04]: changing layout or covering the shell never moves the content in the tree.
 * The counter is a plain `remember`, so it resets if the content is ever recomposed elsewhere.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w1000dp-h800dp")
class ShellResizeTest {

    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivityRule()).around(compose)

    @Test
    fun contentStaysPutAcrossLayoutsAndOverlays() {
        var layout by mutableStateOf(ShellLayout.COMPACT)
        var chrome by mutableStateOf(true)
        compose.setContent {
            TrackForgeShell(
                layout = layout, showChrome = chrome, selected = PrimaryDestination.Library, onSelect = {},
                title = "Library", libraryTabs = emptyList(), selectedLibraryTab = null, onSelectLibraryTab = {},
                onOpenQueue = {}, onOpenSettings = {}, miniPlayer = { Text("mini") }, nowPlayingPane = { Text("pane") },
            ) {
                var count by remember { mutableIntStateOf(0) }
                Text("Count $count", Modifier.clickable { count++ })
            }
        }
        compose.onNodeWithText("Count 0").performClick()
        listOf(ShellLayout.MEDIUM, ShellLayout.EXPANDED, ShellLayout.COMPACT).forEach { next ->
            compose.runOnIdle { layout = next }
            compose.onNodeWithText("Count 1").assertExists()
            if (next.hasNowPlayingPane) compose.onNodeWithTag(NOW_PLAYING_PANE_TAG).assertExists()
        }
        compose.runOnIdle { chrome = false }
        compose.onNodeWithText("Count 1").assertExists()
        compose.runOnIdle { chrome = true }
        compose.onNodeWithText("Count 1").assertExists()
    }
}
