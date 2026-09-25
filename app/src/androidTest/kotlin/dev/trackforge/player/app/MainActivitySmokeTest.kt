package dev.trackforge.player.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * First instrumented test (design plan §21.3 seed). Launches the real
 * [MainActivity] through ActivityScenario: the [dev.trackforge.player.app.TrackForgeApplication]
 * Hilt graph, its eager controllers, and the Compose tree boot end-to-end on
 * device — the layer no Robolectric test can cover.
 *
 * Asserts the default §18.1 tab strip renders. Blank/invalid `LIBRARY_TABS`
 * settings fall back to the full strip in spec order
 * (Artists · Albums · Songs · Folders · Playlists · Queue, plus Settings —
 * see [dev.trackforge.player.core.settings.LibraryTabs]), and the start
 * destination is the Artists route, so every label must exist on a fresh
 * install regardless of library contents.
 *
 * The full browse→play→variant-switch→practice smoke lands here once a
 * seeded-device harness exists; this test guards the boot path it extends.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class MainActivitySmokeTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun launch_rendersDefaultLibraryTabStrip() {
        // First composition: wait for the NavHost + bottom bar rather than
        // asserting immediately after launch.
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Artists").fetchSemanticsNodes().isNotEmpty()
        }

        // onAllNodesWithText (not onNodeWithText): screen titles may repeat a tab
        // label; existence is the contract, uniqueness is not asserted.
        listOf("Artists", "Albums", "Songs", "Folders", "Playlists", "Queue", "Settings")
            .forEach { label ->
                assertThat(compose.onAllNodesWithText(label).fetchSemanticsNodes())
                    .isNotEmpty()
            }
    }
}