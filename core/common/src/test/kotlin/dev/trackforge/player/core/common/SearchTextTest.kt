package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SearchTextTest {

    @Test
    fun `fold strips diacritics, lowercases and applies compatibility decomposition`() {
        assertThat(SearchText.fold("Beyoncé")).isEqualTo("beyonce")
        assertThat(SearchText.fold("ÅNGSTRÖM")).isEqualTo("angstrom")
        assertThat(SearchText.fold("ﬁne")).isEqualTo("fine") // ligature (NFKD, BN-001)
        assertThat(SearchText.fold("１２３")).isEqualTo("123") // full-width digits
    }

    @Test
    fun `tokens split on every non letter or digit run`() {
        assertThat(SearchText.tokens("Crossfade: natural-end (s)")).containsExactly("crossfade", "natural", "end", "s").inOrder()
        assertThat(SearchText.tokens("  --  ")).isEmpty()
        assertThat(SearchText.tokens("Sigur Rós")).containsExactly("sigur", "ros").inOrder()
    }
}
