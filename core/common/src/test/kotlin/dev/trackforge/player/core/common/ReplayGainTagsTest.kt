package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §21.3 R21.3-11 RG/R128 parsing suite. */
class ReplayGainTagsTest {

    @Test
    fun `gain strings in the usual shapes`() {
        assertThat(ReplayGainTags.parseGain("-6.54 dB")).isEqualTo(-6.54f)
        assertThat(ReplayGainTags.parseGain("+3.20 dB")).isEqualTo(3.2f)
        assertThat(ReplayGainTags.parseGain("-6.50dB")).isEqualTo(-6.5f)
        assertThat(ReplayGainTags.parseGain("  -6.50   DB  ")).isEqualTo(-6.5f)
        assertThat(ReplayGainTags.parseGain("-6.50 db")).isEqualTo(-6.5f)
        assertThat(ReplayGainTags.parseGain("-6.5")).isEqualTo(-6.5f)       // missing unit
        assertThat(ReplayGainTags.parseGain("-6,54 dB")).isEqualTo(-6.54f)  // decimal comma
        assertThat(ReplayGainTags.parseGain("0")).isEqualTo(0f)
        assertThat(ReplayGainTags.parseGain("-.5 dB")).isEqualTo(-0.5f)
        assertThat(ReplayGainTags.parseGain("12 dB")).isEqualTo(12f)
    }

    @Test
    fun `garbage gains are rejected`() {
        assertThat(ReplayGainTags.parseGain(null)).isNull()
        assertThat(ReplayGainTags.parseGain("")).isNull()
        assertThat(ReplayGainTags.parseGain("   ")).isNull()
        assertThat(ReplayGainTags.parseGain("loud")).isNull()
        assertThat(ReplayGainTags.parseGain("-6.5 dB extra")).isNull()
        assertThat(ReplayGainTags.parseGain("dB")).isNull()
        assertThat(ReplayGainTags.parseGain("--6.5")).isNull()
        assertThat(ReplayGainTags.parseGain("-6.5 LUFS")).isNull()
        assertThat(ReplayGainTags.parseGain("NaN")).isNull()
        assertThat(ReplayGainTags.parseGain("-99 dB")).isNull()  // out of range
    }

    @Test
    fun `peaks`() {
        assertThat(ReplayGainTags.parsePeak("0.988547")).isEqualTo(0.988547f)
        assertThat(ReplayGainTags.parsePeak(" 1.000000 ")).isEqualTo(1f)
        assertThat(ReplayGainTags.parsePeak("1.2")).isEqualTo(1.2f)  // float source / true peak
        assertThat(ReplayGainTags.parsePeak("0,5")).isEqualTo(0.5f)
        assertThat(ReplayGainTags.parsePeak("0")).isNull()
        assertThat(ReplayGainTags.parsePeak("-0.5")).isNull()
        assertThat(ReplayGainTags.parsePeak("abc")).isNull()
        assertThat(ReplayGainTags.parsePeak("0.9 dB")).isNull()
        assertThat(ReplayGainTags.parsePeak(null)).isNull()
    }

    @Test
    fun `r128 Q7_8 integers`() {
        assertThat(ReplayGainTags.parseR128("0")).isEqualTo(0f)
        assertThat(ReplayGainTags.parseR128("-1792")).isEqualTo(-7f)
        assertThat(ReplayGainTags.parseR128("+256")).isEqualTo(1f)
        assertThat(ReplayGainTags.parseR128(" -384 ")).isEqualTo(-1.5f)
        assertThat(ReplayGainTags.parseR128("32767")).isWithin(1e-4f).of(127.996f)
        assertThat(ReplayGainTags.parseR128("-32768")).isEqualTo(-128f)
        assertThat(ReplayGainTags.parseR128("32768")).isNull()   // outside Q7.8
        assertThat(ReplayGainTags.parseR128("-7.0")).isNull()    // not an integer
        assertThat(ReplayGainTags.parseR128("-7 dB")).isNull()
        assertThat(ReplayGainTags.parseR128("")).isNull()
        assertThat(ReplayGainTags.parseR128(null)).isNull()
    }

    @Test
    fun `r128 converts to the RG reference with plus five`() {
        // −23 LUFS reference → −18 LUFS: value/256 + 5.0 (A-046).
        assertThat(ReplayGainTags.r128ToReplayGainDb(ReplayGainTags.parseR128("-1792")!!)).isEqualTo(-2f)
        assertThat(ReplayGainTags.r128ToReplayGainDb(0f)).isEqualTo(5f)
    }

    @Test
    fun `fromTags reads every field by upper-cased key`() {
        val tags = mapOf(
            "REPLAYGAIN_TRACK_GAIN" to "-6.54 dB",
            "REPLAYGAIN_TRACK_PEAK" to "0.988547",
            "REPLAYGAIN_ALBUM_GAIN" to "-7.10 dB",
            "REPLAYGAIN_ALBUM_PEAK" to "1.000000",
            "R128_TRACK_GAIN" to "-512",
            "R128_ALBUM_GAIN" to "garbage",
        )
        val v = ReplayGainTags.fromTags { tags[it] }
        assertThat(v.trackGainDb).isEqualTo(-6.54f)
        assertThat(v.trackPeak).isEqualTo(0.988547f)
        assertThat(v.albumGainDb).isEqualTo(-7.1f)
        assertThat(v.albumPeak).isEqualTo(1f)
        assertThat(v.r128TrackGainDb).isEqualTo(-2f)
        assertThat(v.r128AlbumGainDb).isNull()
    }
}
