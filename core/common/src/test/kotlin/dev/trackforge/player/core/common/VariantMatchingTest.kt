package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * §6/§21.3 matcher corpus. The Bat Country case is the ratified worked example and MUST pass verbatim.
 *
 * OPEN DECISION — needs product-owner confirmation: the spec's literal example is internally
 * inconsistent about where the root boundary sits. §6 gives the full illustrative paths
 * "Music/Artists/.../04 Bat Country.flac" and "Music/Instrumentals/.../04 Bat Country
 * (Instrumental).flac" and states the resulting normKey is "artists/avenged sevenfold/city of
 * evil/04 bat country" (4 segments, leading "artists/"). But main has one more path segment
 * ("Artists") than instrumental does under "Music/Instrumentals" — under any single shared
 * root-exclusion depth, per-segment normalize+join cannot produce an *identical* string from
 * paths of different segment counts, so the doc's own worked example cannot satisfy both "here
 * is the exact normKey" and "these match" as literally written.
 *
 * The reading implemented here treats "Artists", "Instrumentals", and "Stems" as each being its
 * own registered root's tree URI (three separate `roots` rows per §4, not subfolders scanned out
 * of one shared "Music" parent) — relPath then excludes that folder name for all three, and they
 * collapse to the same 3-segment key. This is the only reading under which the algorithm as
 * specified (per-segment strip-suffix, NFC-casefold, join) actually produces one identical key
 * from the given example paths. It does NOT reproduce the literal "artists/..." string from the
 * doc. If the intended architecture is instead a single shared MAIN root at "Music/" (so "Artists"
 * is a real segment main songs carry but instrumental/stems roots — registered deeper — don't),
 * the matching algorithm needs an explicit rule for dropping that leading category segment, which
 * §6 does not currently state. Flagging for confirmation rather than silently picking a reading.
 */
class VariantMatchingTest {

    @Test
    fun `Bat Country worked example matches main, instrumental, and stems`() {
        val expectedNormKey = "avenged sevenfold/city of evil/04 bat country"

        val mainKey = VariantMatching.normalizeRelPath(
            relPath = "Avenged Sevenfold/City Of Evil/04 Bat Country.flac",
        )
        val instrumentalKey = VariantMatching.normalizeRelPath(
            relPath = "Avenged Sevenfold (Instrumental)/City Of Evil (Instrumental)/04 Bat Country (Instrumental).flac",
            suffixes = VariantMatching.DEFAULT_INSTRUMENTAL_SUFFIXES,
        )
        val stemsDirKey = VariantMatching.normalizeRelPath(
            relPath = "Avenged Sevenfold (Stems)/City Of Evil (Stems)/04 Bat Country (Stems)",
            suffixes = VariantMatching.DEFAULT_STEMS_SUFFIXES,
        )

        assertThat(mainKey).isEqualTo(expectedNormKey)
        assertThat(instrumentalKey).isEqualTo(expectedNormKey)
        assertThat(stemsDirKey).isEqualTo(expectedNormKey)
    }

    @Test
    fun `stem files extract their trailing parenthetical as the stem name`() {
        val names = listOf("Bass", "Drums", "Guitar", "Other", "Piano", "Vocals").map { stem ->
            VariantMatching.extractStemName("04 Bat Country ($stem)")
        }
        assertThat(names).containsExactly("Bass", "Drums", "Guitar", "Other", "Piano", "Vocals").inOrder()
    }

    @Test
    fun `stem file with no trailing parenthetical yields null`() {
        assertThat(VariantMatching.extractStemName("04 Bat Country")).isNull()
    }

    @Test
    fun `matching is case-insensitive per segment`() {
        val a = VariantMatching.normalizeRelPath("AVENGED SEVENFOLD/CITY OF EVIL/04 BAT COUNTRY.FLAC")
        val b = VariantMatching.normalizeRelPath("avenged sevenfold/city of evil/04 bat country.flac")
        assertThat(a).isEqualTo(b)
    }

    @Test
    fun `NFC normalization equates composed and decomposed accents`() {
        val composed = VariantMatching.normalizeSegment("Café")
        val decomposed = VariantMatching.normalizeSegment("Café")
        assertThat(composed).isEqualTo(decomposed)
    }

    @Test
    fun `leading track number is preserved unless the lenient toggle is on`() {
        val strict = VariantMatching.normalizeRelPath("04 Bat Country.flac")
        val lenient = VariantMatching.normalizeRelPath("04 Bat Country.flac", stripLeadingTrackNumber = true)

        assertThat(strict).isEqualTo("04 bat country")
        assertThat(lenient).isEqualTo("bat country")
    }

    @Test
    fun `only one trailing suffix is stripped per segment`() {
        val key = VariantMatching.normalizeRelPath(
            relPath = "Song (Instrumental) (Instrumental).flac",
            suffixes = VariantMatching.DEFAULT_INSTRUMENTAL_SUFFIXES,
        )
        assertThat(key).isEqualTo("song (instrumental)")
    }

    @Test
    fun `stems directory match survives a period in the title`() {
        // Regression: stripLastSegmentExtension must be false for a directory target, or
        // "Mr. Brightside (Stems)" gets truncated at the period as if it were a file extension.
        val mainKey = VariantMatching.normalizeRelPath("The Killers/Mr. Brightside.flac")
        val stemsDirKey = VariantMatching.normalizeRelPath(
            relPath = "The Killers (Stems)/Mr. Brightside (Stems)",
            suffixes = VariantMatching.DEFAULT_STEMS_SUFFIXES,
            stripLastSegmentExtension = false,
        )

        assertThat(stemsDirKey).isEqualTo(mainKey)
        assertThat(mainKey).isEqualTo("the killers/mr. brightside")
    }

    @Test
    fun `orphan paths under different roots do not collide`() {
        val main = VariantMatching.normalizeRelPath("Artist/Album/Track One.flac")
        val unrelated = VariantMatching.normalizeRelPath(
            relPath = "Artist/Album/Track Two (Instrumental).flac",
            suffixes = VariantMatching.DEFAULT_INSTRUMENTAL_SUFFIXES,
        )
        assertThat(main).isNotEqualTo(unrelated)
    }
}
