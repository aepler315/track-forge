package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class LibraryTabsTest {

    @Test
    fun `library views preserve order without readding disabled destinations`() {
        val tabs = LibraryTabs.move(LibraryTabs.toggle(LibraryTabs.ALL, "artists"), 2, 0)
        assertThat(LibraryTabs.libraryViews(tabs).map { it.id })
            .containsExactly("songs", "albums").inOrder()
    }

    @Test
    fun `legacy settings without a library view recover a usable default`() {
        val tabs = LibraryTabs.ALL.map { it.copy(enabled = it.id == "queue") }
        assertThat(LibraryTabs.libraryViews(tabs).map { it.id }).containsExactly("songs")
    }

    @Test
    fun `last library view cannot be disabled while supporting destinations remain enabled`() {
        val tabs = LibraryTabs.ALL.map { it.copy(enabled = it.id !in setOf("artists", "albums")) }
        assertThat(LibraryTabs.toggleLibraryView(tabs, "songs")).isEqualTo(tabs)
    }

    @Test
    fun `library views preserve order and do not append disabled views`() {
        val tabs = LibraryTabs.move(LibraryTabs.ALL, 2, 0).map {
            if (it.id == "albums") it.copy(enabled = false) else it
        }
        assertThat(LibraryTabs.libraryViews(tabs).map { it.id }).containsExactly("songs", "artists").inOrder()
    }

    @Test
    fun `legacy queue only configuration recovers songs without readding all views`() {
        val tabs = LibraryTabs.ALL.map { it.copy(enabled = it.id == "queue") }
        assertThat(LibraryTabs.libraryViews(tabs).map { it.id }).containsExactly("songs")
    }

    @Test
    fun `cannot disable last library view even when legacy destinations remain enabled`() {
        val tabs = LibraryTabs.ALL.map { if (it.id in setOf("artists", "albums")) it.copy(enabled = false) else it }
        assertThat(LibraryTabs.toggleLibraryView(tabs, "songs")).isEqualTo(tabs)
        assertThat(LibraryTabs.toggleLibraryView(tabs, "queue")).isEqualTo(tabs)
    }

    @Test
    fun `library views preserve order and do not resurrect disabled tabs`() {
        val tabs = LibraryTabs.parse("""[{"id":"songs","on":false},{"id":"albums","on":true},{"id":"artists","on":true}]""")
        assertThat(LibraryTabs.libraryViews(tabs).map { it.id })
            .containsExactly("albums", "artists").inOrder()
    }

    @Test
    fun `legacy configuration with only queue enabled has a usable library fallback`() {
        val tabs = LibraryTabs.ALL.map { it.copy(enabled = it.id == "queue") }
        assertThat(LibraryTabs.libraryViews(tabs).map { it.id }).containsExactly("songs")
        assertThat(LibraryTabs.visibleIds(tabs)).containsExactly("queue")
    }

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
