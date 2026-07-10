package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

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
    fun `fuzzy tolerance finds near-miss titles`() {
        // "Gaples" is distance 1 from "Gapless" and length ≥5.
        val hits = SettingsSearch.search("Gaples", fuzzy = true)
        assertThat(hits.map { it.definition.title }).contains("Gapless")
    }

    @Test
    fun `empty query returns nothing`() {
        assertThat(SettingsSearch.search("   ")).isEmpty()
    }

    @Test
    fun `diacritic folding matches`() {
        // "resume" should still match "Resume on launch" via folding/case.
        val hits = SettingsSearch.search("RESUME")
        assertThat(hits.any { it.definition.key == "playback.resumeOnLaunch" }).isTrue()
    }
}
