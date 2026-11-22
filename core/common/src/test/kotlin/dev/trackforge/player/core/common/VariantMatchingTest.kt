package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * §6/§21.3 matcher corpus. The Bat Country case is the ratified worked example and MUST pass verbatim.
 *
 * RESOLVED (product owner delegated the call): §6's literal worked example is internally
 * inconsistent about where the root boundary sits — it gives the full paths
 * "Music/Artists/.../04 Bat Country.flac" and "Music/Instrumentals/.../04 Bat Country
 * (Instrumental).flac" and states the resulting normKey is "artists/avenged sevenfold/city of
 * evil/04 bat country" (4 segments, leading "artists/"). But main has one more path segment
 * ("Artists") than instrumental does under "Music/Instrumentals" — per-segment normalize+join
 * cannot produce an *identical* string from paths of different segment counts, so the doc's own
 * worked example cannot satisfy both "here is the exact normKey" and "these match" as literally
 * written.
 *
 * Implemented reading: "Artists", "Instrumentals", and "Stems" are each their own registered
 * root's tree URI (three separate `roots` rows per §4, not subfolders scanned out of one shared
 * "Music" parent) — relPath excludes that folder name for all three, collapsing to one identical
 * 3-segment key. This is the only reading under which the algorithm as specified (per-segment
 * strip-suffix, NFC-casefold, join) produces one identical key from the given example paths, and
 * it's corroborated by §19.1, which lists "Instrumentals root / Stems root" as their own
 * folder-pickers, distinct from the "Music roots" list-editor for MAIN — i.e. three independently
 * chosen SAF trees, not one shared parent. It does not reproduce the literal "artists/..." string
 * in §6's prose, and it assumes the instrumental/stems trees mirror the main tree at the same
 * relative depth (true in the worked example; not proven true in general).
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

    @Test
    fun `preferred stems layout Artist Album Song folder matches main file`() {
        // StemsRoot name is not in relPath — only Artist/Album/Song.
        val mainKey = VariantMatching.normalizeRelPath(
            "Big Star/#1 Record/In The Street.flac",
        )
        val stemsDirKey = VariantMatching.normalizeRelPath(
            relPath = "Big Star/#1 Record/In The Street",
            stripLastSegmentExtension = false,
        )
        assertThat(mainKey).isEqualTo("big star/#1 record/in the street")
        assertThat(stemsDirKey).isEqualTo(mainKey)
    }

    @Test
    fun `bare stem filenames resolve to themselves when no parenthetical`() {
        assertThat(VariantMatching.resolveStemRawName("drums")).isEqualTo("drums")
        assertThat(VariantMatching.resolveStemRawName("piano")).isEqualTo("piano")
        assertThat(VariantMatching.resolveStemRawName("04 Bat Country (Bass)")).isEqualTo("Bass")
    }

    // ---- [R6-05] extension stripping ----

    @Test
    fun `only an audio extension is stripped from the final segment`() {
        assertThat(VariantMatching.stripExtension("Live 5.15.flac")).isEqualTo("Live 5.15")
        assertThat(VariantMatching.stripExtension("Live 5.15")).isEqualTo("Live 5.15")
        assertThat(VariantMatching.stripExtension("Song.FLAC")).isEqualTo("Song")
        assertThat(VariantMatching.stripExtension("Mr. Brightside")).isEqualTo("Mr. Brightside")
        assertThat(VariantMatching.stripExtension("cover.jpg")).isEqualTo("cover.jpg")
        assertThat(VariantMatching.stripExtension(".flac")).isEqualTo(".flac")
        assertThat(VariantMatching.normalizeRelPath("Artist/Vol. 4/Live 5.15.flac")).isEqualTo("artist/vol. 4/live 5.15")
        assertThat(VariantMatching.normalizeRelPath("Artist/Vol. 4/Live 5.15")).isEqualTo("artist/vol. 4/live 5.15")
    }

    @Test
    fun `every scanner extension is stripped and the list is in section 8-2 order`() {
        assertThat(VariantMatching.AUDIO_EXTENSIONS).containsExactly(
            "flac", "m4a", "mp4", "wav", "aif", "aiff", "aifc", "mp3", "aac", "ogg", "oga", "opus", "wv", "ape", "dsf", "dff",
        ).inOrder()
        for (ext in VariantMatching.AUDIO_EXTENSIONS) {
            assertThat(VariantMatching.stripExtension("Track.$ext")).isEqualTo("Track")
        }
        // Scanner-only extensions keep being stripped until B2 aligns the lists (BN-436).
        for (ext in VariantMatching.LEGACY_SCANNER_EXTENSIONS) {
            assertThat(VariantMatching.stripExtension("Track.$ext")).isEqualTo("Track")
            assertThat(VariantMatching.formatOrder("Track.$ext")).isEqualTo(VariantMatching.AUDIO_EXTENSIONS.size)
        }
        assertThat(VariantMatching.formatOrder("a.FLAC")).isEqualTo(0)
        assertThat(VariantMatching.formatOrder("a.mp3")).isLessThan(VariantMatching.formatOrder("a.ogg"))
        assertThat(VariantMatching.formatOrder("a.txt")).isEqualTo(VariantMatching.AUDIO_EXTENSIONS.size)
    }
}
