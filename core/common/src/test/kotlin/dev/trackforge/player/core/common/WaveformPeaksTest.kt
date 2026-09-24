package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class WaveformPeaksTest {

    @Test
    fun `bin count is 50 per second`() {
        assertThat(WaveformPeaks.binCount(1_000)).isEqualTo(50)
        assertThat(WaveformPeaks.binCount(3_000)).isEqualTo(150)
        assertThat(WaveformPeaks.binCount(0)).isEqualTo(1)
    }

    @Test
    fun `mono envelopes encode min max as signed bytes`() {
        val peaks = WaveformPeaks.fromMonoEnvelopes(
            durationMs = 1_000,
            mins = floatArrayOf(-1f, 0f, 0f),
            maxs = floatArrayOf(1f, 0.25f, 0f),
        )
        assertThat(peaks.bins).isEqualTo(3)
        assertThat(peaks.minAt(0)).isEqualTo(-127)
        assertThat(peaks.maxAt(0)).isEqualTo(127)
        assertThat(peaks.minAt(1)).isEqualTo(0)
        assertThat(peaks.maxAt(1)).isEqualTo(32)
    }

    @Test
    fun `round-trip file bytes`() {
        val original = WaveformPeaks.fromMonoEnvelopes(
            durationMs = 2_000,
            mins = floatArrayOf(-0.2f, -0.8f),
            maxs = floatArrayOf(0.3f, 0.9f),
        )
        val decoded = WaveformPeaks.decode(original.encode())
        assertThat(decoded).isEqualTo(original)
    }

    @Test
    fun `rejects truncated or wrong magic`() {
        assertThat(WaveformPeaks.decode(byteArrayOf(1, 2, 3))).isNull()
        val good = WaveformPeaks.fromMonoEnvelopes(1_000, floatArrayOf(0f), floatArrayOf(1f)).encode()
        good[0] = 'X'.code.toByte()
        assertThat(WaveformPeaks.decode(good)).isNull()
    }
}

class WaveformSeekTest {

    @Test
    fun `x maps linearly to time`() {
        assertThat(WaveformSeek.msForX(0f, 100f, 0, 10_000)).isEqualTo(0L)
        assertThat(WaveformSeek.msForX(50f, 100f, 0, 10_000)).isEqualTo(5_000L)
        assertThat(WaveformSeek.msForX(100f, 100f, 0, 10_000)).isEqualTo(10_000L)
        assertThat(WaveformSeek.xForMs(2_500, 200f, 0, 10_000)).isWithin(0.1f).of(50f)
    }

    @Test
    fun `visible window respects zoom and pan`() {
        val (start, end) = WaveformSeek.visibleWindow(10_000, zoom = 2f, panMs = 1_000)
        assertThat(end - start).isEqualTo(5_000L)
        assertThat(start).isEqualTo(1_000L)
        assertThat(end).isEqualTo(6_000L)
    }

    @Test
    fun `fine scrub slows as the finger pulls down`() {
        assertThat(WaveformSeek.fineScrubFactor(0f)).isEqualTo(1f)
        assertThat(WaveformSeek.fineScrubFactor(48f)).isWithin(0.01f).of(0.5f)
        assertThat(WaveformSeek.fineScrubFactor(1000f)).isLessThan(0.1f)
        assertThat(WaveformSeek.fineScrubFactor(80f, enabled = false)).isEqualTo(1f)
    }
}
