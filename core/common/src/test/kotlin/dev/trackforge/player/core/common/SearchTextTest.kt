package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §7 [R7-03] fold rules: NFKD → strip marks → casefold → punctuation to space → collapse, trim (BN-430). */
class SearchTextTest {

    @Test
    fun `fold strips diacritics, lowercases and applies compatibility decomposition`() {
        assertThat(SearchText.fold("Beyoncé")).isEqualTo("beyonce")
        assertThat(SearchText.fold("ÅNGSTRÖM")).isEqualTo("angstrom")
        assertThat(SearchText.fold("ﬁne")).isEqualTo("fine") // ligature (NFKD, BN-001)
        assertThat(SearchText.fold("１２３")).isEqualTo("123") // full-width digits
    }

    @Test
    fun `fold casefolds beyond lowercase`() {
        assertThat(SearchText.fold("Straße")).isEqualTo("strasse")
        assertThat(SearchText.fold("STRASSE")).isEqualTo("strasse")
        assertThat(SearchText.fold("ΣΊΣΥΦΟΣ")).isEqualTo(SearchText.fold("σίσυφος"))
        assertThat(SearchText.fold("İstanbul")).isEqualTo("istanbul")
    }

    @Test
    fun `fold turns punctuation into spaces, collapses whitespace and trims`() {
        assertThat(SearchText.fold("The Black!")).isEqualTo("the black")
        assertThat(SearchText.fold("  The   Black (Remastered)  ")).isEqualTo("the black remastered")
        assertThat(SearchText.fold("AC/DC")).isEqualTo("ac dc")
        assertThat(SearchText.fold("the black bootleg.flac")).isEqualTo("the black bootleg flac")
        assertThat(SearchText.fold("Guns N' Roses")).isEqualTo("guns n roses")
        assertThat(SearchText.fold("tab\there\nnewline")).isEqualTo("tab here newline")
        assertThat(SearchText.fold("  --  ")).isEmpty()
        assertThat(SearchText.fold("")).isEmpty()
    }

    @Test
    fun `fold is idempotent`() {
        listOf("Beyoncé", "The Black!", "Straße", "AC/DC", "ﬁne  ", "Mötley Crüe – Dr. Feelgood").forEach {
            assertThat(SearchText.fold(SearchText.fold(it))).isEqualTo(SearchText.fold(it))
        }
    }

    @Test
    fun `tokens split on every non letter or digit run`() {
        assertThat(SearchText.tokens("Crossfade: natural-end (s)")).containsExactly("crossfade", "natural", "end", "s").inOrder()
        assertThat(SearchText.tokens("  --  ")).isEmpty()
        assertThat(SearchText.tokens("Sigur Rós")).containsExactly("sigur", "ros").inOrder()
    }

    @Test
    fun `tokens equal fold split on spaces`() {
        listOf("The Black!", "Crossfade: natural-end (s)", "AC/DC", "Straße 5", "x").forEach {
            assertThat(SearchText.tokens(it)).isEqualTo(SearchText.fold(it).split(' '))
        }
    }
}
