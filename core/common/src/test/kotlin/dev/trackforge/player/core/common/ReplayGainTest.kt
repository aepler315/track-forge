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
    fun `r128 fallback when classic missing is converted to the RG reference`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Track,
            trackGainDb = null,
            trackPeak = null,
            albumGainDb = null,
            albumPeak = null,
            r128TrackGainDb = -4.5f,
            r128Enabled = true,
        )
        // −4.5 dB re −23 LUFS → +0.5 dB re −18 LUFS (A-046: value/256 + 5).
        assertThat(r.gainDb).isEqualTo(0.5f)
        assertThat(r.hasData).isTrue()
    }

    @Test
    fun `opus prefers r128 over replaygain when support is on`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Track,
            trackGainDb = -7f,
            trackPeak = 0.9f,
            albumGainDb = null,
            albumPeak = null,
            r128TrackGainDb = -10f,
            r128Enabled = true,
            isOpus = true,
        )
        assertThat(r.gainDb).isEqualTo(-5f)
        assertThat(r.peak).isEqualTo(0.9f)
        assertThat(r.hasData).isTrue()
    }

    @Test
    fun `opus uses replaygain when r128 support is off`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Track,
            trackGainDb = -7f,
            trackPeak = null,
            albumGainDb = null,
            albumPeak = null,
            r128TrackGainDb = -10f,
            r128Enabled = false,
            isOpus = true,
        )
        assertThat(r.gainDb).isEqualTo(-7f)
    }

    @Test
    fun `non-opus prefers replaygain over r128`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Track,
            trackGainDb = -7f,
            trackPeak = null,
            albumGainDb = null,
            albumPeak = null,
            r128TrackGainDb = -10f,
            r128Enabled = true,
            isOpus = false,
        )
        assertThat(r.gainDb).isEqualTo(-7f)
    }

    @Test
    fun `r128 alone with support off is no data`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Track,
            trackGainDb = null,
            trackPeak = null,
            albumGainDb = null,
            albumPeak = null,
            r128TrackGainDb = -10f,
            r128Enabled = false,
        )
        assertThat(r.hasData).isFalse()
        assertThat(r.gainDb).isEqualTo(0f)
    }

    @Test
    fun `smart outside an album context uses track gain even when album gain exists`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Smart,
            trackGainDb = -3f,
            trackPeak = 0.9f,
            albumGainDb = -6f,
            albumPeak = 0.95f,
            albumContext = false,
        )
        assertThat(r.gainDb).isEqualTo(-3f)
        assertThat(r.peak).isEqualTo(0.9f)
    }

    @Test
    fun `smart in an album context uses album gain and falls back to track`() {
        val album = ReplayGain.resolve(
            mode = ReplayGain.Mode.Smart,
            trackGainDb = -3f,
            trackPeak = 0.9f,
            albumGainDb = -6f,
            albumPeak = 0.95f,
            albumContext = true,
        )
        assertThat(album.gainDb).isEqualTo(-6f)
        val noAlbumGain = ReplayGain.resolve(
            mode = ReplayGain.Mode.Smart,
            trackGainDb = -3f,
            trackPeak = 0.9f,
            albumGainDb = null,
            albumPeak = null,
            albumContext = true,
        )
        assertThat(noAlbumGain.gainDb).isEqualTo(-3f)
    }

    @Test
    fun `album r128 counts as album gain for smart and is converted once`() {
        val r = ReplayGain.resolve(
            mode = ReplayGain.Mode.Smart,
            trackGainDb = null,
            trackPeak = null,
            albumGainDb = null,
            albumPeak = null,
            r128TrackGainDb = -1f,
            r128AlbumGainDb = -2f,
            isOpus = true,
        )
        assertThat(r.gainDb).isEqualTo(3f)
    }

    @Test
    fun `preamp switches on hasData`() {
        assertThat(ReplayGain.preampDb(true, 2f, 5f)).isEqualTo(2f)
        assertThat(ReplayGain.preampDb(false, 2f, 5f)).isEqualTo(5f)
    }
}
