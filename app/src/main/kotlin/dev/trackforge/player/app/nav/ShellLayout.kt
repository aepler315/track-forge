package dev.trackforge.player.app.nav

import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.window.core.layout.WindowWidthSizeClass

/**
 * The shell's three layouts, keyed on the Material 3 window width size class (§18.0a [R18.0a-02]):
 *
 * - [COMPACT] (< 600 dp): bottom NavigationBar, mini-player above it, phone layouts.
 * - [MEDIUM] (600-839 dp): NavigationRail; Library views, Folders and Playlists use list-detail;
 *   the mini-player docks at the bottom of the content pane (§18.6 [R18.6-01]).
 * - [EXPANDED] (>= 840 dp): rail + list-detail + a persistent Now Playing/queue pane; the
 *   mini-player hides while that pane shows (§18.0a [R18.0a-03]).
 *
 * Every size and orientation is supported (§18.0a [R18.0a-01]): the manifest sets no
 * screenOrientation, resizeableActivity=false or aspect-ratio lock.
 */
enum class ShellLayout {
    COMPACT,
    MEDIUM,
    EXPANDED,
    ;

    /** §18.1 [R18.1-01]: NavigationBar on compact, NavigationRail on medium/expanded. */
    val navigationType: NavigationSuiteType
        get() = if (this == COMPACT) NavigationSuiteType.NavigationBar else NavigationSuiteType.NavigationRail

    val usesRail: Boolean get() = this != COMPACT

    /** §18.0a [R18.0a-02]: the persistent Now Playing/queue pane is an expanded-only surface. */
    val hasNowPlayingPane: Boolean get() = this == EXPANDED

    companion object {
        const val MEDIUM_MIN_WIDTH_DP = 600f
        const val EXPANDED_MIN_WIDTH_DP = 840f

        fun forWidthDp(widthDp: Float): ShellLayout = when {
            widthDp >= EXPANDED_MIN_WIDTH_DP -> EXPANDED
            widthDp >= MEDIUM_MIN_WIDTH_DP -> MEDIUM
            else -> COMPACT
        }

        fun from(widthClass: WindowWidthSizeClass): ShellLayout = when (widthClass) {
            WindowWidthSizeClass.EXPANDED -> EXPANDED
            WindowWidthSizeClass.MEDIUM -> MEDIUM
            else -> COMPACT
        }
    }
}

/** The current window's layout; recomputed on every resize, fold/unfold and rotation. */
@Composable
fun currentShellLayout(): ShellLayout =
    ShellLayout.from(currentWindowAdaptiveInfo().windowSizeClass.windowWidthSizeClass)

/**
 * Width of the expanded layout's persistent Now Playing/queue pane: 30 % of the window, between
 * 320 and 400 dp, so the list-detail area keeps the larger share (BN-419).
 */
fun nowPlayingPaneWidthDp(windowWidthDp: Float): Float = (windowWidthDp * 0.3f).coerceIn(320f, 400f)
