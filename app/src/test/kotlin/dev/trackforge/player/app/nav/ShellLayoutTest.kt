package dev.trackforge.player.app.nav

import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.window.core.layout.WindowWidthSizeClass
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §18.0a [R18.0a-02] window size classes and §18.1 [R18.1-01] bar/rail choice. */
class ShellLayoutTest {

    @Test
    fun `width thresholds follow the Material 3 size classes`() {
        assertThat(ShellLayout.forWidthDp(0f)).isEqualTo(ShellLayout.COMPACT)
        assertThat(ShellLayout.forWidthDp(599.9f)).isEqualTo(ShellLayout.COMPACT)
        assertThat(ShellLayout.forWidthDp(600f)).isEqualTo(ShellLayout.MEDIUM)
        assertThat(ShellLayout.forWidthDp(839.9f)).isEqualTo(ShellLayout.MEDIUM)
        assertThat(ShellLayout.forWidthDp(840f)).isEqualTo(ShellLayout.EXPANDED)
        assertThat(ShellLayout.forWidthDp(1920f)).isEqualTo(ShellLayout.EXPANDED)
    }

    @Test
    fun `the window size class maps one to one`() {
        assertThat(ShellLayout.from(WindowWidthSizeClass.COMPACT)).isEqualTo(ShellLayout.COMPACT)
        assertThat(ShellLayout.from(WindowWidthSizeClass.MEDIUM)).isEqualTo(ShellLayout.MEDIUM)
        assertThat(ShellLayout.from(WindowWidthSizeClass.EXPANDED)).isEqualTo(ShellLayout.EXPANDED)
    }

    @Test
    fun `bar on compact, rail on medium and expanded`() {
        assertThat(ShellLayout.COMPACT.navigationType).isEqualTo(NavigationSuiteType.NavigationBar)
        assertThat(ShellLayout.MEDIUM.navigationType).isEqualTo(NavigationSuiteType.NavigationRail)
        assertThat(ShellLayout.EXPANDED.navigationType).isEqualTo(NavigationSuiteType.NavigationRail)
    }

    @Test
    fun `only expanded has the persistent Now Playing pane`() {
        assertThat(ShellLayout.entries.filter { it.hasNowPlayingPane }).containsExactly(ShellLayout.EXPANDED)
    }

    @Test
    fun `the Now Playing pane takes 30 percent between 320 and 400 dp`() {
        assertThat(nowPlayingPaneWidthDp(840f)).isEqualTo(320f)
        assertThat(nowPlayingPaneWidthDp(1200f)).isEqualTo(360f)
        assertThat(nowPlayingPaneWidthDp(2560f)).isEqualTo(400f)
    }

    @Test
    fun `the four primary destinations are Library, Folders, Playlists, Search`() {
        assertThat(PrimaryDestination.entries.map { it.label })
            .containsExactly("Library", "Folders", "Playlists", "Search").inOrder()
    }

    @Test
    fun `Queue, Settings and Now Playing are overlay routes, browse routes are not`() {
        listOf("queue", "settings", "nowplaying", PRACTICE_ROUTE, SETUP_ROUTE, EQ_ROUTE, "music-folders")
            .forEach { assertThat(isOverlayRoute(it)).isTrue() }
        listOf("artists", "albums", "songs", "folders", "playlists", "search")
            .forEach { assertThat(isOverlayRoute(it)).isFalse() }
        assertThat(isOverlayRoute(null)).isFalse()
    }
}
