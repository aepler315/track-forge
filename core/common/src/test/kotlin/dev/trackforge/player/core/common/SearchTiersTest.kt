package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.SearchTiers.SongFields
import org.junit.jupiter.api.Test

/** §7 [R7-11] tiers 1–8, [R7-07] per-value matching, no mid-word substrings, no tier 9 (BN-433, BN-434). */
class SearchTiersTest {

    private fun tier(query: String, song: SongFields, includeFileNames: Boolean = true) =
        SearchTiers.classify(query, song, includeFileNames)

    @Test
    fun `tier 1 is folded title equality, punctuation and case ignored`() {
        assertThat(tier("the black", SongFields(title = "The Black!"))).isEqualTo(1)
        assertThat(tier("The Black", SongFields(title = "the  black"))).isEqualTo(1)
        assertThat(tier("beyonce", SongFields(title = "Beyoncé"))).isEqualTo(1)
    }

    @Test
    fun `tier 2 is a character prefix of the title`() {
        assertThat(tier("the black", SongFields(title = "The Black (Remastered)"))).isEqualTo(2)
        assertThat(tier("the black", SongFields(title = "The Blackening"))).isEqualTo(2)
        assertThat(tier("the black", SongFields(title = "The Black Parade"))).isEqualTo(2)
    }

    @Test
    fun `tier 3 is a contiguous token run, last token may be a prefix`() {
        // "paint it bl" itself is a character prefix of the whole title, so tier 2.
        assertThat(tier("paint it bl", SongFields(title = "Paint It Black"))).isEqualTo(2)
        assertThat(tier("paint it bl", SongFields(title = "Rolling Stones - Paint It Black"))).isEqualTo(3)
        assertThat(tier("it bl", SongFields(title = "Paint It Black"))).isEqualTo(3)
        assertThat(tier("it black", SongFields(title = "Paint It Black"))).isEqualTo(3)
        assertThat(tier("black", SongFields(title = "Back in Black"))).isEqualTo(3)
        assertThat(tier("in black", SongFields(title = "Men in Black"))).isEqualTo(3)
        // Not contiguous / not in order.
        assertThat(tier("paint black", SongFields(title = "Paint It Black"))).isNull()
        assertThat(tier("black paint", SongFields(title = "Paint It Black"))).isNull()
        // Only the last token may be a prefix.
        assertThat(tier("pai it black", SongFields(title = "Paint It Black"))).isNull()
    }

    @Test
    fun `a mid-word substring matches no tier`() {
        assertThat(tier("bird", SongFields(title = "Blackbird"))).isNull()
        assertThat(tier("lack", SongFields(title = "Blackbird"))).isNull()
        assertThat(tier("the black", SongFields(title = "Blackbird"))).isNull()
        assertThat(tier("bird", SongFields(title = "x", artists = listOf("Blackbird Band")))).isNull()
        assertThat(tier("leg", SongFields(title = "x", fileName = "bootleg.flac"))).isNull()
        assertThat(tier("lack", SongFields(title = "x", genres = listOf("Blackgaze")))).isNull()
    }

    @Test
    fun `interpretation - a one-word query is a character prefix of Blackbird, so tier 2`() {
        // BN-433: the plan's "Blackbird for black matches no exact tier" contradicts its own tier-2
        // character-prefix rule; the explicit rule wins.
        assertThat(tier("black", SongFields(title = "Blackbird"))).isEqualTo(2)
    }

    @Test
    fun `tier 4 is artist or album artist exact or prefix, per value`() {
        assertThat(tier("the black", SongFields(title = "Lonely Boy", artists = listOf("The Black Keys")))).isEqualTo(4)
        assertThat(tier("dan auerbach", SongFields(title = "x", artists = listOf("The Black Keys", "Dan Auerbach")))).isEqualTo(4)
        assertThat(tier("the black", SongFields(title = "x", albumArtists = listOf("The Black")))).isEqualTo(4)
        // Per value: a joined "A; B" string must not create a cross-value match.
        assertThat(tier("keys dan", SongFields(title = "x", artists = listOf("The Black Keys", "Dan Auerbach")))).isNull()
    }

    @Test
    fun `tier 5 is album exact or prefix`() {
        assertThat(tier("the black", SongFields(title = "Enter Sandman", album = "The Black Album"))).isEqualTo(5)
        assertThat(tier("the black album", SongFields(title = "Enter Sandman", album = "The Black Album"))).isEqualTo(5)
    }

    @Test
    fun `tier 6 is artist or album whole-word, per value`() {
        assertThat(tier("black", SongFields(title = "War Pigs", artists = listOf("Black Sabbath")))).isEqualTo(4)
        assertThat(tier("sabbath", SongFields(title = "War Pigs", artists = listOf("Black Sabbath")))).isEqualTo(6)
        assertThat(tier("black", SongFields(title = "x", artists = listOf("Ozzy", "Big Black")))).isEqualTo(6)
        assertThat(tier("black", SongFields(title = "x", album = "Back in Black"))).isEqualTo(6)
        assertThat(tier("black", SongFields(title = "x", albumArtists = listOf("Jack Black")))).isEqualTo(6)
    }

    @Test
    fun `tier 7 is a token match in genre, composer or comment, per value`() {
        assertThat(tier("the black", SongFields(title = "Frostbite", genres = listOf("The Black Metal")))).isEqualTo(7)
        assertThat(tier("black", SongFields(title = "x", genres = listOf("Rock", "Black Metal")))).isEqualTo(7)
        assertThat(tier("black", SongFields(title = "x", composers = listOf("Cilla Black")))).isEqualTo(7)
        assertThat(tier("the black", SongFields(title = "Untagged Demo", comment = "the black one, remaster later"))).isEqualTo(7)
        assertThat(tier("rock black", SongFields(title = "x", genres = listOf("Rock", "Black Metal")))).isNull()
    }

    @Test
    fun `tier 8 is a token match on fileName plus relPath`() {
        val song = SongFields(title = null, fileName = "the black bootleg.flac", relPath = "Bootlegs/1999/the black bootleg.flac")
        assertThat(tier("the black", song)).isEqualTo(8)
        assertThat(tier("bootlegs 1999", song)).isEqualTo(8)
        assertThat(tier("flac", song)).isEqualTo(8)
        assertThat(tier("the black", song, includeFileNames = false)).isNull() // R7-18
    }

    @Test
    fun `each item takes its best tier`() {
        val song = SongFields(
            title = "The Black",
            artists = listOf("The Black"),
            album = "The Black",
            genres = listOf("the black"),
            fileName = "the black.flac",
        )
        assertThat(tier("the black", song)).isEqualTo(1)
        assertThat(tier("the black", song.copy(title = "Other"))).isEqualTo(4)
        assertThat(tier("the black", song.copy(title = "Other", artists = emptyList()))).isEqualTo(5)
    }

    @Test
    fun `no tier 9 - a partial token match is null`() {
        assertThat(tier("the black", SongFields(title = "Fade to Black"))).isNull()
        assertThat(tier("the black", SongFields(title = "War Pigs", artists = listOf("Black Sabbath")))).isNull()
        assertThat(tier("", SongFields(title = "Anything"))).isNull()
        assertThat(tier("  !! ", SongFields(title = "Anything"))).isNull()
    }

    @Test
    fun `the-black fixture items land in their expected tiers`() {
        val expected = listOf(
            SongFields(title = "The Black") to 1,
            SongFields(title = "The Blackout") to 2,
            SongFields(title = "The Black Parade") to 2,
            SongFields(title = "Lonely Boy", artists = listOf("The Black Keys")) to 4,
            SongFields(title = "Enter Sandman", album = "The Black Album") to 5,
            SongFields(title = "Frostbite", genres = listOf("the black metal")) to 7,
            SongFields(title = "Untagged Demo", comment = "the black one, remaster later") to 7,
            SongFields(fileName = "the black bootleg.flac") to 8,
            SongFields(title = "Back in Black") to null,
            SongFields(title = "Blackbird") to null,
        )
        val q = SearchTiers.Query("The Black")
        expected.forEach { (song, tier) -> assertThat(SearchTiers.classify(q, song)).isEqualTo(tier) }
    }

    @Test
    fun `names use tiers 1 to 3 only`() {
        assertThat(SearchTiers.classifyName("the black", "The Black")).isEqualTo(1)
        assertThat(SearchTiers.classifyName("the black", "The Black Album")).isEqualTo(2)
        assertThat(SearchTiers.classifyName("black al", "The Black Album")).isEqualTo(3)
        assertThat(SearchTiers.classifyName("bird", "Blackbird")).isNull()
        assertThat(SearchTiers.classifyName("x", null)).isNull()
    }
}
