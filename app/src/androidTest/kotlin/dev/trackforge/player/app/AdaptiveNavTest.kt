package dev.trackforge.player.app

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import dev.trackforge.player.app.nav.NOW_PLAYING_PANE_TAG
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * §18.0a [R18.0a-05] on a device: the bar and rail follow the window width, the Now Playing pane
 * shows on expanded only, and a resize keeps the browse position. Playback and queue across a
 * resize are in [LibraryPlaybackFlowTest].
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class AdaptiveNavTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun leaveSetup() = compose.skipSetupIfShown()

    @After
    fun resetWidth() = WindowWidth.reset()

    @Test
    fun navigationFollowsWidth_andKeepsTheLibraryView() {
        WindowWidth.set(COMPACT_DP)
        waitForShell(rail = false, pane = false)
        albumsTab().performClick()

        WindowWidth.set(MEDIUM_DP)
        waitForShell(rail = true, pane = false)
        albumsTab().assertIsSelected()

        WindowWidth.set(EXPANDED_DP)
        waitForShell(rail = true, pane = true)
        albumsTab().assertIsSelected()

        WindowWidth.set(COMPACT_DP)
        waitForShell(rail = false, pane = false)
        albumsTab().assertIsSelected()
    }

    /** The tab, not the screen title of the same name. */
    private fun albumsTab() = compose.onNode(hasText("Albums") and isSelectable())

    /** The rail starts in the window's upper half, the bar sits in its lower half. */
    private fun waitForShell(rail: Boolean, pane: Boolean) = compose.waitUntil(20_000) {
        runCatching {
            val top = compose.onNodeWithTag("nav-library").fetchSemanticsNode().boundsInRoot.top
            val height = compose.onRoot().fetchSemanticsNode().boundsInRoot.height
            val hasPane = compose.onAllNodesWithTag(NOW_PLAYING_PANE_TAG).fetchSemanticsNodes().isNotEmpty()
            (top < height / 2) == rail && hasPane == pane
        }.getOrDefault(false)
    }

    private companion object {
        const val COMPACT_DP = 400
        const val MEDIUM_DP = 700
        const val EXPANDED_DP = 1000
    }
}
