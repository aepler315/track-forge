package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class AndroidAutoTabsTest {

    @Test
    fun `blank or garbage falls back to the ratified default`() {
        assertThat(AndroidAutoTabs.parse("")).isEqualTo(AndroidAutoTabs.DEFAULT)
        assertThat(AndroidAutoTabs.parse("not-json")).isEqualTo(AndroidAutoTabs.DEFAULT)
        assertThat(AndroidAutoTabs.parse("[]")).isEqualTo(AndroidAutoTabs.DEFAULT)
    }

    @Test
    fun `unknown ids are dropped and order is kept`() {
        assertThat(AndroidAutoTabs.parse("""["songs","nope","artists"]"""))
            .containsExactly("songs", "artists")
            .inOrder()
    }

    /** §19.12: the options are Artists · Albums · Playlists · Songs; a stored `folders` is ignored. */
    @Test
    fun `legacy folders tab is ignored and not offered`() {
        assertThat(AndroidAutoTabs.ALL).containsExactly("artists", "albums", "playlists", "songs").inOrder()
        assertThat(AndroidAutoTabs.parse("""["folders","artists"]""")).containsExactly("artists")
        assertThat(AndroidAutoTabs.parse("""["folders"]""")).isEqualTo(AndroidAutoTabs.DEFAULT)
        assertThat(SettingsRegistry.require(AndroidAutoTabs.KEY).options.map { it.value })
            .containsExactly("artists", "albums", "playlists", "songs").inOrder()
    }

    @Test
    fun `duplicates collapse`() {
        assertThat(AndroidAutoTabs.parse("""["songs","songs","albums"]"""))
            .containsExactly("songs", "albums")
            .inOrder()
    }
}
