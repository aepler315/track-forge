package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class StemMixTest {

    @Test
    fun `unity mix is all ones`() {
        val gains = StemMix.linearGains(
            listOf(StemMix.Lane(), StemMix.Lane(), StemMix.Lane()),
        )
        assertThat(gains.toList()).containsExactly(1f, 1f, 1f).inOrder()
    }

    @Test
    fun `mute zeros that lane`() {
        val gains = StemMix.linearGains(
            listOf(
                StemMix.Lane(mute = true),
                StemMix.Lane(gainDb = 0f),
            ),
        )
        assertThat(gains[0]).isEqualTo(0f)
        assertThat(gains[1]).isEqualTo(1f)
    }

    @Test
    fun `solo silences non-soloed lanes`() {
        val gains = StemMix.linearGains(
            listOf(
                StemMix.Lane(solo = true),
                StemMix.Lane(),
                StemMix.Lane(solo = true, gainDb = 6f),
            ),
        )
        assertThat(gains[0]).isEqualTo(1f)
        assertThat(gains[1]).isEqualTo(0f)
        assertThat(gains[2]).isGreaterThan(1.9f)
        assertThat(gains[2]).isLessThan(2.1f)
    }

    @Test
    fun `minus six dB is half amplitude`() {
        val g = StemMix.dbToLinear(-6f)
        assertThat(g).isGreaterThan(0.50f)
        assertThat(g).isLessThan(0.51f)
    }

    @Test
    fun `master fader scales every lane`() {
        val gains = StemMix.linearGains(
            listOf(StemMix.Lane(), StemMix.Lane()),
            masterDb = -6f,
        )
        assertThat(gains[0]).isGreaterThan(0.50f)
        assertThat(gains[0]).isLessThan(0.51f)
        assertThat(gains[1]).isEqualTo(gains[0])
    }

    @Test
    fun `mute wins over solo`() {
        val gains = StemMix.linearGains(listOf(StemMix.Lane(mute = true, solo = true)))
        assertThat(gains[0]).isEqualTo(0f)
    }

    @Test
    fun `profile then saved then tweaks — later layers win per stem`() {
        val profile = mapOf("Drums" to StemMix.Lane(mute = true), "Vocals" to StemMix.Lane(gainDb = -3f))
        val saved = mapOf("Drums" to StemMix.Lane(mute = false, gainDb = -6f))
        val tweaks = mapOf("Vocals" to StemMix.Lane(solo = true))
        val mix = StemMix.compose(profile, saved, applySaved = true, tweaks)
        assertThat(mix["Drums"]!!.mute).isFalse()
        assertThat(mix["Drums"]!!.gainDb).isEqualTo(-6f)
        assertThat(mix["Vocals"]!!.solo).isTrue()
        assertThat(mix.containsKey("Bass")).isFalse()
    }

    @Test
    fun `always-flat skips saved mix but keeps profile`() {
        val profile = mapOf("Drums" to StemMix.Lane(mute = true))
        val saved = mapOf("Drums" to StemMix.Lane(mute = false), "Vocals" to StemMix.Lane(mute = true))
        val mix = StemMix.compose(profile, saved, applySaved = false)
        assertThat(mix["Drums"]!!.mute).isTrue()
        assertThat(mix.containsKey("Vocals")).isFalse()
    }

    @Test
    fun `session master override beats saved master`() {
        assertThat(StemMix.composeMaster(savedMasterDb = -6f, sessionMasterDb = 3f, sessionMasterSet = true))
            .isEqualTo(3f)
        assertThat(StemMix.composeMaster(savedMasterDb = -6f, applySaved = true, sessionMasterSet = false))
            .isEqualTo(-6f)
        assertThat(StemMix.composeMaster(savedMasterDb = -6f, applySaved = false, sessionMasterSet = false))
            .isEqualTo(0f)
    }

    @Test
    fun `altered is true when a profile is applied even if faders look flat`() {
        assertThat(StemMix.isAltered(emptyMap(), profileApplied = true)).isTrue()
        assertThat(StemMix.isAltered(emptyMap(), profileApplied = false)).isFalse()
        assertThat(StemMix.isAltered(mapOf("Drums" to StemMix.Lane(mute = true)))).isTrue()
    }
}
