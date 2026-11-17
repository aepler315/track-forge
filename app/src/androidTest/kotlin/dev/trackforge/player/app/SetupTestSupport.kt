package dev.trackforge.player.app

import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick

/**
 * §18.0 [R18.0-01] (BN-262): a fresh test database has no MAIN root, so the first launch opens
 * Setup over the library shell. Tests that drive the shell leave it the way a user would (Skip).
 * The auto-open is decided after the first database read, so this waits briefly for it.
 */
internal fun AndroidComposeTestRule<*, *>.skipSetupIfShown(timeoutMs: Long = 3_000) {
    val shown = runCatching {
        waitUntil(timeoutMs) { onAllNodesWithText("Welcome to TrackForge").fetchSemanticsNodes().isNotEmpty() }
    }.isSuccess
    if (shown) {
        onNodeWithText("Skip setup").performClick()
        waitForIdle()
    }
}
