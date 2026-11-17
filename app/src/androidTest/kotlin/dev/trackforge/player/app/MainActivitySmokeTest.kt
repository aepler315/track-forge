package dev.trackforge.player.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * First instrumented test (design plan §21.3 seed). Launches the real
 * [MainActivity] through ActivityScenario: the [dev.trackforge.player.app.TrackForgeApplication]
 * Hilt graph, its eager controllers, and the Compose tree boot end-to-end on
 * device — the layer no Robolectric test can cover.
 *
 * Asserts the primary shell and subordinate Library views render. Settings and
 * Queue are explicit toolbar actions, not competing primary destinations.
 *
 * The full browse→play→variant-switch→practice smoke lives in
 * [LibraryPlaybackFlowTest], which seeds the device database directly; this
 * test guards the boot path it extends.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class MainActivitySmokeTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    /** A fresh database opens Setup first (R18.0-01, BN-262); these tests drive the shell. */
    @Before
    fun leaveSetup() = compose.skipSetupIfShown()

    @Test
    fun launch_rendersPrimaryNavigationAndLibraryViews() {
        // First composition: wait for the NavHost + bottom bar rather than
        // asserting immediately after launch.
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Artists").fetchSemanticsNodes().isNotEmpty()
        }

        // onAllNodesWithText (not onNodeWithText): screen titles may repeat a tab
        // label; existence is the contract, uniqueness is not asserted.
        listOf("Library", "Artists", "Albums", "Songs", "Folders", "Playlists", "Search")
            .forEach { label ->
                assertThat(compose.onAllNodesWithText(label).fetchSemanticsNodes())
                    .isNotEmpty()
            }
        compose.onNodeWithContentDescription("Settings").assertIsDisplayed()
        compose.onNodeWithContentDescription("Queue").assertIsDisplayed()
    }

    @Test
    fun settings_backRestoresLibrary() {
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Search settings").assertIsDisplayed()
        // Root entries are the §19 sections (SettingsSection); "Music library" predates them.
        compose.onNodeWithText("Audio Engine").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Songs").assertIsDisplayed()
    }

    @Test
    fun search_opensSearchField() {
        compose.onNodeWithText("Search", substring = false).performClick()
        compose.onNodeWithText("Search music").assertIsDisplayed()
    }
}