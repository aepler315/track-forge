package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §7 [R7-14] fuzzy layer: Damerau-Levenshtein ≤1 at 5+ chars, ≤2 at 9+ chars (BN-435). */
class TermDictionaryTest {

    private val dict = TermDictionary.build(
        listOf("The Black", "Avenged Sevenfold", "Metallica", "Beyoncé", "Paint It Black", null, "", "Blackened"),
    )

    @Test
    fun `terms are folded tokens`() {
        assertThat("black" in dict).isTrue()
        assertThat("BEYONCE" in dict).isTrue()
        assertThat("sevenfold" in dict).isTrue()
        assertThat("the black" in dict).isFalse() // tokens, not phrases
        assertThat(dict.size).isEqualTo(9)
    }

    @Test
    fun `one edit allowed from five characters`() {
        assertThat(dict.lookup("blakc").map { it.term }).containsExactly("black") // transposition
        assertThat(dict.lookup("blck").map { it.term }).isEmpty() // 4 chars: exact only
        assertThat(dict.lookup("black").first()).isEqualTo(TermDictionary.Match("black", 0))
        assertThat(dict.lookup("paimt").map { it.term }).containsExactly("paint")
        assertThat(dict.lookup("bxxck").map { it.term }).isEmpty() // 2 edits at 5 chars
    }

    @Test
    fun `two edits allowed from nine characters`() {
        assertThat(dict.lookup("sevenfodl").map { it.term }).containsExactly("sevenfold") // 9 chars, 1 transposition
        assertThat(dict.lookup("metalicaa").map { it.term }).containsExactly("metallica") // 2 edits
        assertThat(dict.lookup("metxxicaa").map { it.term }).isEmpty() // 3+ edits
        assertThat(dict.lookup("metalica").map { it.term }).containsExactly("metallica") // 8 chars, 1 edit
    }

    @Test
    fun `short terms only match exactly`() {
        assertThat(dict.lookup("it").map { it.term }).containsExactly("it")
        assertThat(dict.lookup("ti").map { it.term }).isEmpty()
        assertThat(dict.lookup("").map { it.term }).isEmpty()
    }

    @Test
    fun `results are nearest first then alphabetical, and limited`() {
        val d = TermDictionary.build(listOf("abcdx abcde abcdy abcdz"))
        assertThat(d.lookup("abcde").map { it.term }).containsExactly("abcde", "abcdx", "abcdy", "abcdz").inOrder()
        assertThat(d.lookup("abcde", limit = 2).map { it.term }).containsExactly("abcde", "abcdx").inOrder()
    }

    @Test
    fun `allowance table`() {
        assertThat((0..12).map(TermDictionary::maxDistance)).containsExactly(0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2).inOrder()
        assertThat(TermDictionary.EMPTY.lookup("anything")).isEmpty()
    }
}
