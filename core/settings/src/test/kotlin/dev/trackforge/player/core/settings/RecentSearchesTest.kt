package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §7 [R7-20] / §19.7 Recent searches: typed versioned value, capacity 10, nothing in incognito. */
class RecentSearchesTest {

    @Test
    fun `records newest first, dedupes case-insensitively and caps at capacity`() {
        var list = emptyList<String>()
        for (i in 1..12) list = RecentSearches.record(list, "query $i", incognito = false)
        assertThat(list).hasSize(RecentSearches.CAPACITY)
        assertThat(list.first()).isEqualTo("query 12")
        assertThat(list.last()).isEqualTo("query 3")
        list = RecentSearches.record(list, "  QUERY   5 ", incognito = false)
        assertThat(list.first()).isEqualTo("QUERY 5")
        assertThat(list.count { it.equals("query 5", ignoreCase = true) }).isEqualTo(1)
    }

    @Test
    fun `incognito, the toggle off and blank queries record nothing`() {
        val list = listOf("a")
        assertThat(RecentSearches.record(list, "b", incognito = true)).isEqualTo(list)
        assertThat(RecentSearches.record(list, "b", incognito = false, enabled = false)).isEqualTo(list)
        assertThat(RecentSearches.record(list, "   ", incognito = false)).isEqualTo(list)
    }

    @Test
    fun `encode and parse round-trip through the versioned envelope`() {
        val list = listOf("metallica", "the black")
        val raw = RecentSearches.encode(list)
        assertThat(raw).isEqualTo("""{"version":1,"queries":["metallica","the black"]}""")
        assertThat(RecentSearches.parse(raw)).isEqualTo(list)
        assertThat(RecentSearches.parse("""["a","b"]""")).containsExactly("a", "b").inOrder()
        assertThat(RecentSearches.parse("garbage")).isEmpty()
        assertThat(RecentSearches.parse("""{"version":9,"queries":["x"]}""")).isEmpty()
        assertThat(SettingsRegistry.internalDefaults[RecentSearches.KEY]).isEqualTo(RecentSearches.encode(emptyList()))
    }

    @Test
    fun `remove drops one entry regardless of case`() {
        assertThat(RecentSearches.remove(listOf("Abc", "def"), "abc")).containsExactly("def")
    }
}
