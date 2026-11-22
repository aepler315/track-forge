package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §7 match definitions [R7-11], per-value matching [R7-07], diacritic post-filter [R7-04]. */
class SearchTiersTest {

    private fun tier(query: String, doc: SearchDoc, files: Boolean = true, folding: Boolean = true) =
        SearchTiers.classify(SearchTiers.query(query, folding), doc, files)

    private fun title(t: String) = SearchDoc(title = t)

    @Test
    fun `tier 1 is folded title equality`() {
        assertThat(tier("the black", title("The Black!"))).isEqualTo(1)
        assertThat(tier("THE  BLACK", title("the black"))).isEqualTo(1)
        assertThat(tier("the black", title("The Black (Remastered)"))).isNotEqualTo(1)
    }

    @Test
    fun `tier 2 is a character prefix of the title`() {
        assertThat(tier("the black", title("The Blackening"))).isEqualTo(2)
        assertThat(tier("the black", title("The Black (Remastered)"))).isEqualTo(2)
        assertThat(tier("bla", title("Blackbird"))).isEqualTo(2)
    }

    @Test
    fun `tier 3 is a contiguous token run and the last token may prefix-match`() {
        assertThat(tier("black", title("Back in Black"))).isEqualTo(3)
        assertThat(tier("it black", title("Paint It Black"))).isEqualTo(3)
        assertThat(tier("it bl", title("Paint It Black"))).isEqualTo(3)
        assertThat(tier("paint it bl", title("Paint It Black"))).isEqualTo(2)
        // Not contiguous, wrong order, or a non-final prefix: no title tier.
        assertThat(tier("paint black", title("Paint It Black"))).isNull()
        assertThat(tier("black it", title("Paint It Black"))).isNull()
        assertThat(tier("pai it", title("Paint It Black"))).isNull()
    }

    @Test
    fun `a mid-word substring matches no tier`() {
        assertThat(tier("black", title("Blackbird"))).isEqualTo(2) // prefix of the title
        assertThat(tier("bird", title("Blackbird"))).isNull()
        assertThat(tier("lack", title("Back in Black"))).isNull()
        assertThat(tier("black", SearchDoc(title = "x", fileName = "01 Unblackened.flac", relPath = "A/Unblackened"))).isNull()
    }

    @Test
    fun `tier 4 is artist or album-artist exact or prefix, per value`() {
        assertThat(tier("the black keys", SearchDoc("Lonely Boy", artists = listOf("The Black Keys")))).isEqualTo(4)
        assertThat(tier("the bl", SearchDoc("Lonely Boy", albumArtists = listOf("The Black Keys")))).isEqualTo(4)
        assertThat(tier("queen", SearchDoc("Under Pressure", artists = listOf("David Bowie", "Queen")))).isEqualTo(4)
    }

    @Test
    fun `tier 5 is album exact or prefix`() {
        assertThat(tier("back in", SearchDoc("Hells Bells", album = "Back in Black"))).isEqualTo(5)
        assertThat(tier("back in black", SearchDoc("Hells Bells", album = "Back in Black"))).isEqualTo(5)
    }

    @Test
    fun `tier 6 is whole words in an artist value or the album`() {
        assertThat(tier("keys", SearchDoc("Lonely Boy", artists = listOf("The Black Keys")))).isEqualTo(6)
        assertThat(tier("in black", SearchDoc("Hells Bells", album = "Back in Black"))).isEqualTo(6)
    }

    @Test
    fun `multi-value fields never match across two values (R7-07)`() {
        val doc = SearchDoc("Song", artists = listOf("David Bowie", "Queen Latifah"), genres = listOf("Hard Rock", "Blues"))
        assertThat(tier("bowie queen", doc)).isNull()
        assertThat(tier("rock blues", doc)).isNull()
        assertThat(tier("hard rock", doc)).isEqualTo(7)
        assertThat(tier("latifah", doc)).isEqualTo(6)
    }

    @Test
    fun `tier 7 is a token match in genre, composer or comment`() {
        assertThat(tier("rock", SearchDoc("S", genres = listOf("Progressive Rock")))).isEqualTo(7)
        assertThat(tier("zimmer", SearchDoc("S", composers = listOf("Hans Zimmer")))).isEqualTo(7)
        assertThat(tier("ripped", SearchDoc("S", comment = "Ripped from vinyl"))).isEqualTo(7)
        assertThat(tier("gress", SearchDoc("S", genres = listOf("Progressive Rock")))).isNull()
    }

    @Test
    fun `tier 8 is a token match in file name or path, and can be switched off`() {
        val doc = SearchDoc("Untitled", fileName = "04 Bat Country.flac", relPath = "Avenged Sevenfold/City of Evil/04 Bat Country.flac")
        assertThat(tier("bat country", doc)).isEqualTo(8)
        assertThat(tier("city of evil", doc)).isEqualTo(8)
        assertThat(tier("flac", doc)).isEqualTo(8)
        assertThat(tier("bat country", doc, files = false)).isNull()
    }

    @Test
    fun `each item lands in its best tier`() {
        val doc = SearchDoc("Black", artists = listOf("Black Sabbath"), album = "Black", genres = listOf("black metal"))
        assertThat(tier("black", doc)).isEqualTo(1)
        val artistFirst = SearchDoc("Paranoid", artists = listOf("Black Sabbath"), album = "Back in Black")
        assertThat(tier("black", artistFirst)).isEqualTo(4)
    }

    @Test
    fun `there is no partial-token tier`() {
        val doc = SearchDoc("Yesterday", artists = listOf("The Beatles"), album = "Help!")
        assertThat(tier("beatles yesterday", doc)).isNull()
        assertThat(tier("zzz", doc)).isNull()
    }

    @Test
    fun `empty or punctuation-only queries match nothing`() {
        assertThat(tier("", title("Anything"))).isNull()
        assertThat(tier("  -- ", title("Anything"))).isNull()
    }

    @Test
    fun `diacritics fold by default and are compared raw when folding is off (R7-04)`() {
        val doc = title("Résumé")
        assertThat(tier("resume", doc)).isEqualTo(1)
        assertThat(tier("resume", doc, folding = false)).isNull()
        assertThat(tier("RÉSUMÉ", doc, folding = false)).isEqualTo(1)
        // Decomposed input (e + U+0301) equals the precomposed tag.
        assertThat(tier("résumé", doc, folding = false)).isEqualTo(1)
        assertThat(tier("beyonc", SearchDoc("Halo", artists = listOf("Beyoncé")), folding = false)).isEqualTo(4)
        assertThat(tier("beyonce", SearchDoc("Halo", artists = listOf("Beyoncé")), folding = false)).isNull()
    }

    @Test
    fun `titleTier serves names of albums, artists, playlists and folders (R7-05)`() {
        val q = SearchTiers.query("road")
        assertThat(SearchTiers.titleTier(q, "Road")).isEqualTo(1)
        assertThat(SearchTiers.titleTier(q, "Road Trip")).isEqualTo(2)
        assertThat(SearchTiers.titleTier(q, "Abbey Road")).isEqualTo(3)
        assertThat(SearchTiers.titleTier(q, "Broadway")).isNull()
    }
}
