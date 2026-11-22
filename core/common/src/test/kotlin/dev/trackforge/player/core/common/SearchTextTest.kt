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

    // ---- [R7-03] fold: NFKD, strip marks, casefold, punctuation to space, collapse, trim ----

    @Test
    fun `punctuation becomes a space and whitespace collapses`() {
        assertThat(SearchText.fold("The Black!")).isEqualTo("the black")
        assertThat(SearchText.fold("  AC/DC  ")).isEqualTo("ac dc")
        assertThat(SearchText.fold("Don't Stop — Believin'")).isEqualTo("don t stop believin")
        assertThat(SearchText.fold("a\t\n  b")).isEqualTo("a b")
        assertThat(SearchText.fold("...")).isEmpty()
        assertThat(SearchText.fold("")).isEmpty()
    }

    @Test
    fun `symbols are kept so C++ is not C (BN-430)`() {
        assertThat(SearchText.fold("C++")).isEqualTo("c++")
        assertThat(SearchText.fold("\$uicideboy\$")).isEqualTo("\$uicideboy\$")
        assertThat(SearchText.tokens("C++")).containsExactly("c")
    }

    @Test
    fun `casefold is locale independent and maps special forms`() {
        assertThat(SearchText.fold("Straße")).isEqualTo("strasse")
        assertThat(SearchText.fold("STRASSE")).isEqualTo("strasse")
        assertThat(SearchText.fold("ΟΔΥΣΣΕΥΣ")).isEqualTo(SearchText.fold("οδυσσευς"))
        assertThat(SearchText.fold("İstanbul")).isEqualTo("istanbul")
        assertThat(SearchText.fold("DIYARBAKIR")).isEqualTo(SearchText.fold("diyarbakır"))
    }

    @Test
    fun `fold is idempotent`() {
        for (s in listOf("The Black!", "Beyoncé — Halo (Live)", "ﬁne  ＡＢＣ", "Straße", "Ωmega/αlpha", "C++ & C#")) {
            val once = SearchText.fold(s)
            assertThat(SearchText.fold(once)).isEqualTo(once)
        }
    }

    @Test
    fun `keeping marks still casefolds and unifies composed and decomposed forms (R7-04)`() {
        assertThat(SearchText.fold("RÉSUMÉ!", stripMarks = false)).isEqualTo("résumé")
        assertThat(SearchText.fold("re\u0301sume\u0301", stripMarks = false)).isEqualTo("résumé")
        assertThat(SearchText.fold("résumé", stripMarks = false)).isNotEqualTo(SearchText.fold("resume", stripMarks = false))
        assertThat(SearchText.tokens("Sigur Rós", stripMarks = false)).containsExactly("sigur", "rós").inOrder()
    }
}
