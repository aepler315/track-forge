package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.Locale

/**
 * §21.3 [R21.3-27] sort-order suite for §7 [R7-13] / §5 [R5-48] / §18.1 [R18.1-10] /
 * §18.11 [R18.11-03]: articles, accents, case, digits, empty values, sort tags, id tie-break.
 */
class SortKeysTest {

    private data class Row(val id: Long, val title: String?, val sortTag: String? = null)

    private val keys = SortKeys(Locale.ENGLISH)

    private fun sorted(vararg rows: Row, sk: SortKeys = keys): List<Long> =
        rows.sortedWith(sk.comparator(display = { it.title }, sortTag = { it.sortTag }, id = { it.id })).map { it.id }

    /** Sorting by stored keys (BINARY string order, then id) must equal the comparator. */
    private fun sortedByStoredKey(vararg rows: Row, sk: SortKeys = keys): List<Long> =
        rows.map { Triple(sk.key(it.title, it.sortTag), it.id, it) }
            .sortedWith(compareBy({ it.first }, { it.second }))
            .map { it.second }

    @Test
    fun `leading articles are ignored while the setting is on`() {
        val rows = arrayOf(Row(1, "The Zombies"), Row(2, "A Perfect Circle"), Row(3, "An Cafe"), Row(4, "Muse"))
        assertThat(sorted(*rows)).containsExactly(3L, 4L, 2L, 1L).inOrder()
        assertThat(sortedByStoredKey(*rows)).containsExactly(3L, 4L, 2L, 1L).inOrder()
    }

    @Test
    fun `articles count when the setting is off`() {
        val off = SortKeys(Locale.ENGLISH, ignoreLeadingArticles = false)
        val rows = arrayOf(Row(1, "The Zombies"), Row(2, "A Perfect Circle"), Row(4, "Muse"))
        assertThat(sorted(*rows, sk = off)).containsExactly(2L, 4L, 1L).inOrder()
    }

    @Test
    fun `only a whole leading article followed by a space is stripped`() {
        assertThat(SortKeys.stripLeadingArticle("The Black")).isEqualTo("Black")
        assertThat(SortKeys.stripLeadingArticle("the black")).isEqualTo("black")
        assertThat(SortKeys.stripLeadingArticle("A-ha")).isEqualTo("A-ha")
        assertThat(SortKeys.stripLeadingArticle("Theory of a Deadman")).isEqualTo("Theory of a Deadman")
        assertThat(SortKeys.stripLeadingArticle("Anthrax")).isEqualTo("Anthrax")
        assertThat(SortKeys.stripLeadingArticle("The")).isEqualTo("The")
        assertThat(SortKeys.stripLeadingArticle("The ")).isEqualTo("The ")
        assertThat(SortKeys.stripLeadingArticle("The The")).isEqualTo("The")
        assertThat(keys.sortText("  The Black  ")).isEqualTo("Black")
    }

    @Test
    fun `a caller-supplied article list replaces the default`() {
        val german = SortKeys(Locale.GERMAN, articles = listOf("Die", "Der", "Das"))
        assertThat(german.sortText("Die Ärzte")).isEqualTo("Ärzte")
        assertThat(german.sortText("The Cure")).isEqualTo("The Cure")
        assertThat(SortKeys.articlesFor(Locale.FRENCH)).isEqualTo(SortKeys.ENGLISH_ARTICLES)
    }

    @Test
    fun `accents sort with their base letters`() {
        val rows = arrayOf(Row(1, "Zebra"), Row(2, "Éclair"), Row(3, "Dog"), Row(4, "eagle"), Row(5, "Fish"))
        val order = sorted(*rows)
        assertThat(order).containsExactly(3L, 4L, 2L, 5L, 1L).inOrder()
        assertThat(sortedByStoredKey(*rows)).isEqualTo(order)
    }

    @Test
    fun `case is ignored, and equal values fall to the id tie-break`() {
        assertThat(sorted(Row(9, "abba"), Row(3, "ABBA"), Row(5, "Abba"))).containsExactly(3L, 5L, 9L).inOrder()
        assertThat(sorted(Row(2, "beta"), Row(1, "Alpha"))).containsExactly(1L, 2L).inOrder()
        assertThat(sorted(Row(2, "apple"), Row(1, "Banana"))).containsExactly(2L, 1L).inOrder()
        assertThat(keys.key("Résumé")).isEqualTo(keys.key("RESUME"))
    }

    @Test
    fun `digits sort numerically`() {
        val rows = arrayOf(Row(1, "Track 10"), Row(2, "Track 2"), Row(3, "Track 1"), Row(4, "Track 02b"), Row(5, "Track 100"))
        assertThat(sorted(*rows)).containsExactly(3L, 2L, 4L, 1L, 5L).inOrder()
        assertThat(sortedByStoredKey(*rows)).containsExactly(3L, 2L, 4L, 1L, 5L).inOrder()
        // Digit runs, not grouped numbers (as ICU numeric collation): "10,000" compares as 10.
        assertThat(sorted(Row(1, "1999"), Row(2, "2112"), Row(3, "10,000 Days"))).containsExactly(3L, 1L, 2L).inOrder()
        assertThat(sorted(Row(2, "Alpha"), Row(1, "9"))).containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun `empty values sort last`() {
        val rows = arrayOf(Row(1, null), Row(2, "Zz Top"), Row(3, "   "), Row(4, "Abba"), Row(5, ""))
        assertThat(sorted(*rows)).containsExactly(4L, 2L, 1L, 3L, 5L).inOrder()
        assertThat(sortedByStoredKey(*rows)).containsExactly(4L, 2L, 1L, 3L, 5L).inOrder()
        assertThat(keys.key(null)).isEqualTo(SortKeys.EMPTY_KEY)
        assertThat(keys.key("The")).isNotEqualTo(SortKeys.EMPTY_KEY) // "The" alone is a value
    }

    @Test
    fun `sort tags win over the display value and are not article-stripped`() {
        val rows = arrayOf(
            Row(1, "Beatles", sortTag = null),
            Row(2, "The Rolling Stones", sortTag = "Rolling Stones, The"),
            Row(3, "Alpha", sortTag = "Zulu"),
            Row(4, "The Doors", sortTag = "The Doors"),
        )
        // Beatles, Rolling Stones, The Doors (tag kept as tagged: T…), Zulu
        assertThat(sorted(*rows)).containsExactly(1L, 2L, 4L, 3L).inOrder()
        assertThat(sortedByStoredKey(*rows)).containsExactly(1L, 2L, 4L, 3L).inOrder()
        assertThat(keys.sortText("Alpha", sortTag = "  ")).isEqualTo("Alpha") // blank tag = absent
    }

    @Test
    fun `id is the final tie-break in compare`() {
        assertThat(keys.compare("Same", 1, "same", 2)).isLessThan(0)
        assertThat(keys.compare("Same", 7, "same", 2)).isGreaterThan(0)
        assertThat(keys.compare(null, 1, null, 1)).isEqualTo(0)
    }

    @Test
    fun `stored keys are hex text, never empty, and stable`() {
        val k = keys.key("The Black")
        assertThat(k).matches("0[0-9a-f]+")
        assertThat(keys.key("Black")).isEqualTo(k)
        assertThat(SortKeys(Locale.ENGLISH).key("The Black")).isEqualTo(k)
    }

    @Test
    fun `numeric padding keeps numbers comparable`() {
        assertThat(SortKeys.numericPad("Track 7")).isEqualTo("Track 017")
        assertThat(SortKeys.numericPad("007")).isEqualTo("017")
        assertThat(SortKeys.numericPad("0")).isEqualTo("010")
        assertThat(SortKeys.numericPad("12345678901")).isEqualTo("1112345678901")
    }

    @Test
    fun `fast-scroll section label uses the sort text`() {
        assertThat(keys.sectionLabel("The Black")).isEqualTo("B")
        assertThat(keys.sectionLabel("éclair")).isEqualTo("E")
        assertThat(keys.sectionLabel("10,000 Days")).isEqualTo("#")
        assertThat(keys.sectionLabel(null)).isEqualTo("#")
        assertThat(keys.sectionLabel("Rolling", sortTag = "Stones")).isEqualTo("S")
    }
}
