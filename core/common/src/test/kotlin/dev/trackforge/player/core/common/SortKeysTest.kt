package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import com.ibm.icu.text.Collator
import com.ibm.icu.text.RuleBasedCollator
import com.ibm.icu.util.ULocale
import org.junit.jupiter.api.Test

/**
 * [R21.3-27] sort order suite: articles, accents, case, digits, empty values, sort tags and the
 * songId tie-break ([R7-13], [R5-48], [R18.1-10], [R18.11-03]). The keyer is ICU4J configured
 * exactly as [IcuCollationKeyer] configures the platform's ICU.
 */
class SortKeysTest {

    private fun keyer(locale: String = "en"): CollationKeyer {
        val collator = Collator.getInstance(ULocale(locale))
        (collator as RuleBasedCollator).numericCollation = true
        return CollationKeyer { collator.getCollationKey(it).toByteArray() }
    }

    private val en = keyer()

    private fun sorted(vararg values: String, ignoreArticles: Boolean = true, keyer: CollationKeyer = en): List<String> =
        values.toList().sortedBy { SortKeys.key(it, keyer, ignoreArticles = ignoreArticles) }

    @Test
    fun `leading articles are ignored when the setting is on`() {
        assertThat(sorted("The Beatles", "Aerosmith", "A Perfect Circle", "An Horse", "Cream"))
            .containsExactly("Aerosmith", "The Beatles", "Cream", "An Horse", "A Perfect Circle").inOrder()
    }

    @Test
    fun `leading articles count when the setting is off`() {
        assertThat(sorted("The Beatles", "Aerosmith", "Cream", "Tool", ignoreArticles = false))
            .containsExactly("Aerosmith", "Cream", "The Beatles", "Tool").inOrder()
    }

    @Test
    fun `only a whole leading article followed by more text is stripped`() {
        assertThat(SortKeys.stripLeadingArticle("The The")).isEqualTo("The")
        assertThat(SortKeys.stripLeadingArticle("THE  Black Keys")).isEqualTo("Black Keys")
        assertThat(SortKeys.stripLeadingArticle("A")).isEqualTo("A")
        assertThat(SortKeys.stripLeadingArticle("The ")).isEqualTo("The")
        assertThat(SortKeys.stripLeadingArticle("Theory of a Deadman")).isEqualTo("Theory of a Deadman")
        assertThat(SortKeys.stripLeadingArticle("A-ha")).isEqualTo("A-ha")
        assertThat(SortKeys.stripLeadingArticle("Anthrax")).isEqualTo("Anthrax")
        assertThat(SortKeys.stripLeadingArticle("An Albatross")).isEqualTo("Albatross")
        assertThat(SortKeys.stripLeadingArticle("Los Lobos", listOf("los", "el"))).isEqualTo("Lobos")
    }

    @Test
    fun `accents sort beside their base letter, not after z`() {
        assertThat(sorted("Zebra", "Émile", "Eagle", "Etta", "Ångström", "Abba"))
            .containsExactly("Abba", "Ångström", "Eagle", "Émile", "Etta", "Zebra").inOrder()
    }

    @Test
    fun `an accent only breaks a tie`() {
        assertThat(sorted("resumé", "resume", "résumé")).containsExactly("resume", "resumé", "résumé").inOrder()
    }

    @Test
    fun `case does not group, it only breaks a tie`() {
        assertThat(sorted("banana", "Apple", "apple", "Banana", "cherry"))
            .containsExactly("apple", "Apple", "banana", "Banana", "cherry").inOrder()
    }

    @Test
    fun `digits sort numerically`() {
        assertThat(sorted("Track 10", "Track 2", "Track 1", "Track 100"))
            .containsExactly("Track 1", "Track 2", "Track 10", "Track 100").inOrder()
        assertThat(sorted("99 Luftballons", "7 Rings", "1979", "10,000 Days"))
            .containsExactly("7 Rings", "10,000 Days", "99 Luftballons", "1979").inOrder()
    }

    @Test
    fun `empty values sort last`() {
        val keys = listOf("Zulu", "", "   ", "Alpha").map { it to SortKeys.key(it, en) }
        assertThat(keys.sortedBy { it.second }.map { it.first.trim() }).containsExactly("Alpha", "Zulu", "", "").inOrder()
        assertThat(SortKeys.key(null, en)).isEqualTo(SortKeys.EMPTY_KEY)
        assertThat(SortKeys.key("", en)).isEqualTo(SortKeys.EMPTY_KEY)
        // Above every possible hex key, in SQLite BINARY order too.
        assertThat(SortKeys.EMPTY_KEY > "ffffffff").isTrue()
    }

    @Test
    fun `the sort tag replaces the display value and is used as written`() {
        val bowie = SortKeys.key("David Bowie", en, sortTag = "Bowie, David")
        val beatles = SortKeys.key("The Beatles", en, sortTag = "Beatles, The")
        val cream = SortKeys.key("Cream", en)
        assertThat(listOf("cream" to cream, "bowie" to bowie, "beatles" to beatles).sortedBy { it.second }.map { it.first })
            .containsExactly("beatles", "bowie", "cream").inOrder()
        // No article stripping inside a sort tag.
        assertThat(SortKeys.sortText("x", sortTag = "The Who")).isEqualTo("The Who")
        // A blank sort tag is no sort tag.
        assertThat(SortKeys.sortText("The Who", sortTag = "  ")).isEqualTo("Who")
    }

    @Test
    fun `songId is the final tie-break`() {
        data class Row(val id: Long, val title: String)
        val rows = listOf(Row(9, "Intro"), Row(3, "Intro"), Row(5, "intro"), Row(1, "Outro"), Row(4, "Intro"))
        val out = rows.sortedWith(SortKeys.comparator({ SortKeys.key(it.title, en) }, { it.id }))
        assertThat(out.map { it.id }).containsExactly(5L, 3L, 4L, 9L, 1L).inOrder()
    }

    @Test
    fun `string order of stored keys equals collator order`() {
        val collator = Collator.getInstance(ULocale("en")).also { (it as RuleBasedCollator).numericCollation = true }
        val values = listOf(
            "Abba", "abba", "Ångström", "Zebra", "10cc", "2Pac", "résumé", "resume", "Björk", "Bjork",
            "ZZ Top", "a-ha", "AC/DC", "ACDC", "Ünloco", "U2", "東京事変", "Ωmega", "!!!", "…And Justice for All",
        )
        val byCollator = values.sortedWith { a, b -> collator.compare(a, b) }
        val byKey = values.sortedBy { SortKeys.key(it, en, ignoreArticles = false) }
        assertThat(byKey).containsExactlyElementsIn(byCollator).inOrder()
    }

    @Test
    fun `collation follows the locale`() {
        // Swedish files Å after Z; English files it with A.
        assertThat(sorted("Zebra", "Ångström", "Abba", keyer = keyer("sv"))).containsExactly("Abba", "Zebra", "Ångström").inOrder()
        assertThat(sorted("Zebra", "Ångström", "Abba")).containsExactly("Abba", "Ångström", "Zebra").inOrder()
    }

    @Test
    fun `whitespace runs do not change the key`() {
        assertThat(SortKeys.key("Pink  Floyd ", en)).isEqualTo(SortKeys.key("Pink Floyd", en))
    }
}
