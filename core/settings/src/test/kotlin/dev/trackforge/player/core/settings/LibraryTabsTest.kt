package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class LibraryTabsTest {

    @Test
    fun `blank or garbage falls back to all six on in spec order`() {
        assertThat(LibraryTabs.parse("").map { it.id }).containsExactly(
            "artists", "albums", "songs", "folders", "playlists", "queue",
        ).inOrder()
        assertThat(LibraryTabs.parse("not-json").all { it.enabled }).isTrue()
        assertThat(LibraryTabs.parse("[]").map { it.id }).containsExactlyElementsIn(
            LibraryTabs.ALL.map { it.id },
        ).inOrder()
    }

    @Test
    fun `encode then parse round-trips order and enabled flags`() {
        val original = LibraryTabs.toggle(
            LibraryTabs.move(LibraryTabs.ALL, from = 0, to = 2),
            id = "songs",
        )
        val roundTripped = LibraryTabs.parse(LibraryTabs.encode(original))
        assertThat(roundTripped.map { it.id to it.enabled })
            .containsExactlyElementsIn(original.map { it.id to it.enabled })
            .inOrder()
    }

    @Test
    fun `toggle cannot disable the last remaining tab`() {
        var tabs = LibraryTabs.ALL
        for (id in listOf("albums", "songs", "folders", "playlists", "queue")) {
            tabs = LibraryTabs.toggle(tabs, id)
        }
        assertThat(LibraryTabs.visibleIds(tabs)).containsExactly("artists")
        val still = LibraryTabs.toggle(tabs, "artists")
        assertThat(LibraryTabs.visibleIds(still)).containsExactly("artists")
    }

    @Test
    fun `unknown ids are dropped and missing tabs are appended on`() {
        val raw = """[{"id":"songs","on":true},{"id":"nope","on":true}]"""
        val tabs = LibraryTabs.parse(raw)
        assertThat(tabs.first().id).isEqualTo("songs")
        assertThat(tabs.map { it.id }).containsExactly(
            "songs", "artists", "albums", "folders", "playlists", "queue",
        ).inOrder()
        assertThat(tabs.filter { it.id != "songs" }.all { it.enabled }).isTrue()
    }

    @Test
    fun `move out of range is a no-op`() {
        assertThat(LibraryTabs.move(LibraryTabs.ALL, from = -1, to = 0)).isEqualTo(LibraryTabs.ALL)
        assertThat(LibraryTabs.move(LibraryTabs.ALL, from = 0, to = 99)).isEqualTo(LibraryTabs.ALL)
    }
}
