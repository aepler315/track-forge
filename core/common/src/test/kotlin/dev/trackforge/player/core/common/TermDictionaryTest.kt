package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** §7 fuzzy layer thresholds [R7-14]. */
class TermDictionaryTest {

    private fun dict(vararg terms: String) = TermDictionary().apply { add(terms.toList()) }

    @Test
    fun `thresholds are 0 below 5 chars, 1 from 5 and 2 from 9`() {
        assertThat((1..4).map(TermDictionary::maxDistance).toSet()).containsExactly(0)
        assertThat((5..8).map(TermDictionary::maxDistance).toSet()).containsExactly(1)
        assertThat((9..20).map(TermDictionary::maxDistance).toSet()).containsExactly(2)
    }

    @Test
    fun `a 5 to 8 char term matches at one edit, including a transposition`() {
        val d = dict("black", "parade", "brightside")
        assertThat(d.lookup("blakc").map { it.term }).containsExactly("black")
        assertThat(d.lookup("blck").map { it.term }).isEmpty() // 4 chars: no fuzzy
        assertThat(d.lookup("parede")).containsExactly(TermDictionary.Match("parade", 1))
        assertThat(d.lookup("paredd")).isEmpty() // two edits at 6 chars
    }

    @Test
    fun `a 9+ char term matches at two edits`() {
        val d = dict("brightside", "wonderwall")
        assertThat(d.lookup("brigthsied").map { it.term }).containsExactly("brightside")
        assertThat(d.lookup("wonferwal").map { it.term }).containsExactly("wonderwall")
        assertThat(d.lookup("wxnfxrwxll")).isEmpty()
    }

    @Test
    fun `short terms only match exactly`() {
        val d = dict("tool", "toll")
        assertThat(d.lookup("tool")).containsExactly(TermDictionary.Match("tool", 0))
        assertThat(d.lookup("tolo")).isEmpty()
    }

    @Test
    fun `results are nearest first, then alphabetical`() {
        val d = dict("stone", "stole", "store", "stones")
        assertThat(d.lookup("stone").map { it.term }).containsExactly("stone", "stole", "stones", "store").inOrder()
    }

    @Test
    fun `terms are reference counted for incremental maintenance`() {
        val d = TermDictionary()
        d.add(listOf("black", "parade"))
        d.add(listOf("black"))
        d.remove(listOf("black"))
        assertThat("black" in d).isTrue()
        d.remove(listOf("black", "never-added"))
        assertThat("black" in d).isFalse()
        assertThat(d.lookup("blakc")).isEmpty()
        assertThat(d.size).isEqualTo(1)
        d.clear()
        assertThat(d.size).isEqualTo(0)
    }

    @Test
    fun `bounded distance agrees with the reference implementation`() {
        val random = Random(7314)
        val alphabet = "abcde"
        repeat(4000) {
            val a = String(CharArray(random.nextInt(0, 11)) { alphabet[random.nextInt(alphabet.length)] })
            val b = String(CharArray(random.nextInt(0, 11)) { alphabet[random.nextInt(alphabet.length)] })
            val exact = damerauLevenshtein(a, b)
            for (max in 1..2) {
                val bounded = TermDictionary.boundedDamerauLevenshtein(a, b, max)
                if (exact <= max) assertThat(bounded).isEqualTo(exact) else assertThat(bounded).isGreaterThan(max)
            }
        }
    }
}
