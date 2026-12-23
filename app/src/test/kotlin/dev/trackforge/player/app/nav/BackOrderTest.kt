package dev.trackforge.player.app.nav

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.app.nav.BackOrder.Action
import org.junit.jupiter.api.Test

/** The shell's rows of the §18.0b [R18.0b-04] Back order, as a pure resolver. */
class BackOrderTest {

    private fun resolve(route: String?, detailOpen: Boolean = false, first: String = "artists") =
        BackOrder.resolve(BackOrder.State(route, detailOpen, first))

    @Test
    fun `Queue, Settings and Now Playing are dismissed first`() {
        listOf("queue", "settings", "nowplaying", PRACTICE_ROUTE).forEach { route ->
            assertThat(resolve(route, detailOpen = true)).isEqualTo(Action.POP_OVERLAY)
        }
    }

    @Test
    fun `an open detail pane returns to its list before the destination changes`() {
        assertThat(resolve("albums", detailOpen = true)).isEqualTo(Action.CLOSE_DETAIL)
        assertThat(resolve("folders", detailOpen = true)).isEqualTo(Action.CLOSE_DETAIL)
        assertThat(resolve("artists", detailOpen = true)).isEqualTo(Action.CLOSE_DETAIL)
    }

    @Test
    fun `a non-start Library view or destination goes to Library's first view`() {
        listOf("albums", "songs", "folders", "playlists", "search").forEach { route ->
            assertThat(resolve(route)).isEqualTo(Action.GO_TO_LIBRARY_FIRST_VIEW)
        }
    }

    @Test
    fun `the first view follows the user's Library view order`() {
        assertThat(resolve("songs", first = "songs")).isEqualTo(Action.EXIT)
        assertThat(resolve("artists", first = "songs")).isEqualTo(Action.GO_TO_LIBRARY_FIRST_VIEW)
    }

    @Test
    fun `Library's first view with nothing open exits`() {
        assertThat(resolve("artists")).isEqualTo(Action.EXIT)
        assertThat(resolve(null)).isEqualTo(Action.EXIT)
    }
}
