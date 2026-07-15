package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ReplayGainTest {

    @Test
    fun `smart prefers album when present`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Smart,
            trackGainDb = -3f,
            trackPeak = 0.9f,
            albumGainDb = -6f,
            albumPeak = 0.95f,
        )
        assertThat(r.gainDb).isEqualTo(-6f)
        assertThat(r.peak).isEqualTo(0.95f)
        assertThat(r.hasData).isTrue()
    }

    @Test
    fun `smart falls back to track`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Smart,
            trackGainDb = -2f,
            trackPeak = 0.8f,
            albumGainDb = null,
            albumPeak = null,
        )
        assertThat(r.gainDb).isEqualTo(-2f)
        assertThat(r.hasData).isTrue()
    }

    @Test
    fun `off yields zero gain`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Off,
            trackGainDb = -9f,
            trackPeak = 1f,
            albumGainDb = -9f,
            albumPeak = 1f,
        )
        assertThat(r.gainDb).isEqualTo(0f)
        assertThat(r.hasData).isFalse()
    }

    @Test
    fun `r128 fallback when classic missing`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Track,
            trackGainDb = null,
            trackPeak = null,
            albumGainDb = null,
            albumPeak = null,
            r128TrackGainDb = -4.5f,
            r128Enabled = true,
        )
        assertThat(r.gainDb).isEqualTo(-4.5f)
        assertThat(r.hasData).isTrue()
    }

    @Test
    fun `preamp switches on hasData`() {
        assertThat(ReplayGain.preampDb(true, 2f, 5f)).isEqualTo(2f)
        assertThat(ReplayGain.preampDb(false, 2f, 5f)).isEqualTo(5f)
    }
}
