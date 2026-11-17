package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §7 [R7-17]: settings search reuses SearchText.fold and the §7 tier rules (BN-441). */
class SettingsSearchTest {

    @Test
    fun `exact title match ranks above keyword contains`() {
        val hits = SettingsSearch.search("Gapless")
        assertThat(hits).isNotEmpty()
        assertThat(hits.first().definition.title).isEqualTo("Gapless")
        assertThat(hits.first().rank).isEqualTo(0)
    }

    @Test
    fun `keyword search finds settings across sections`() {
        val hits = SettingsSearch.search("scrobble")
        assertThat(hits.map { it.definition.key }).contains("stats.nowPlayingBroadcast")
    }

    @Test
    fun `fuzzy is always on and finds near-miss titles`() {
        // "Gaplss" is distance 1 from "Gapless" and length ≥5 (and not a prefix of it).
        val hits = SettingsSearch.search("Gaplss")
        assertThat(hits.map { it.definition.title }).contains("Gapless")
        assertThat(hits.first { it.definition.title == "Gapless" }.rank).isEqualTo(SettingsSearch.RANK_FUZZY)
    }

    @Test
    fun `single-word typo inside a multi-word title matches per word`() {
        // "Crossfade: natural end" — the typo is in one word of a multi-word title.
        val hits = SettingsSearch.search("crosfade natural")
        assertThat(hits.map { it.definition.key }).contains("playback.crossfadeNaturalSec")
        assertThat(hits.first().definition.key).isEqualTo("playback.crossfadeNaturalSec")
    }

    @Test
    fun `multi-token query matches title words in any order`() {
        val hits = SettingsSearch.search("ceiling limiter")
        val hit = hits.first { it.definition.key == "audio.limiterCeilingDb" }
        assertThat(hit.rank).isEqualTo(SettingsSearch.RANK_TITLE_WORDS)
        assertThat(hits.first().definition.key).isEqualTo("audio.limiterCeilingDb")
    }

    @Test
    fun `title prefix ranks above word match`() {
        val hits = SettingsSearch.search("limiter cei")
        assertThat(hits.first().definition.key).isEqualTo("audio.limiterCeilingDb")
        assertThat(hits.first().rank).isEqualTo(1)
    }

    @Test
    fun `short tokens need a word prefix, not fuzzy`() {
        // "gapx" (4 chars) is one edit from "gaps"-like words but short tokens never fuzz.
        assertThat(SettingsSearch.search("gapx")).isEmpty()
    }

    @Test
    fun `empty query returns nothing`() {
        assertThat(SettingsSearch.search("   ")).isEmpty()
        assertThat(SettingsSearch.search(" --- ")).isEmpty()
    }

    @Test
    fun `case and diacritics fold`() {
        assertThat(SettingsSearch.search("RÉSUMÉ").any { it.definition.key == "playback.resumeOnLaunch" }).isTrue()
    }

    @Test
    fun `removed and internal keys never appear`() {
        assertThat(SettingsSearch.search("genius")).isEmpty()
        assertThat(SettingsSearch.search("activeStemProfileId")).isEmpty()
    }

    @Test
    fun `contiguous title words rank as tier 3, last token as a prefix`() {
        val hits = SettingsSearch.search("natural en")
        val hit = hits.first { it.definition.key == "playback.crossfadeNaturalSec" }
        assertThat(hit.rank).isEqualTo(SettingsSearch.RANK_TITLE_RUN)
    }

    @Test
    fun `punctuation in the title folds to a word boundary`() {
        // "Crossfade: natural end" folds to "crossfade natural end" (R7-03), so the colon is no obstacle.
        val hits = SettingsSearch.search("crossfade natural end")
        assertThat(hits.first().definition.key).isEqualTo("playback.crossfadeNaturalSec")
        assertThat(hits.first().rank).isEqualTo(SettingsSearch.RANK_EXACT)
    }
}
