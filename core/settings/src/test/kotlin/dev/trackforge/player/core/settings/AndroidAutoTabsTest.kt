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
        assertThat(AndroidAutoTabs.parse("""["folders","nope","artists"]"""))
            .containsExactly("folders", "artists")
            .inOrder()
    }

    @Test
    fun `duplicates collapse`() {
        assertThat(AndroidAutoTabs.parse("""["songs","songs","albums"]"""))
            .containsExactly("songs", "albums")
            .inOrder()
    }
}
