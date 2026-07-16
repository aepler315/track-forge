package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PlayWindowResolverTest {

    @Test
    fun `full file without silence or cue`() {
        val r = PlayWindowResolver.resolve(
            PlayWindowResolver.Input(fileDurationMs = 180_000L, displayStartMs = 0L),
        )
        assertThat(r.window.startMs).isEqualTo(0L)
        assertThat(r.window.endMs).isEqualTo(180_000L)
        assertThat(r.absoluteStartMs).isEqualTo(0L)
    }

    @Test
    fun `cue child maps relative resume into absolute file time`() {
        val r = PlayWindowResolver.resolve(
            PlayWindowResolver.Input(
                fileDurationMs = 600_000L,
                cueStartMs = 60_000L,
                cueEndMs = 120_000L,
                displayStartMs = 5_000L,
            ),
        )
        assertThat(r.window.startMs).isEqualTo(60_000L)
        assertThat(r.window.endMs).isEqualTo(120_000L)
        assertThat(r.window.displayDurationMs).isEqualTo(60_000L)
        assertThat(r.absoluteStartMs).isEqualTo(65_000L)
        assertThat(r.window.toDisplay(65_000L)).isEqualTo(5_000L)
    }

    @Test
    fun `silence skip trims within max and leaves audio`() {
        val r = PlayWindowResolver.resolve(
            PlayWindowResolver.Input(
                fileDurationMs = 60_000L,
                silenceSkip = true,
                maxTrimMsPerEnd = 5_000L,
                measured = SilenceMeasure(leadMs = 3_000L, trailMs = 4_000L),
            ),
        )
        assertThat(r.window.startMs).isEqualTo(3_000L)
        assertThat(r.window.endMs).isEqualTo(56_000L)
    }

    @Test
    fun `silence skip respects maxTrimMsPerEnd`() {
        val r = PlayWindowResolver.resolve(
            PlayWindowResolver.Input(
                fileDurationMs = 60_000L,
                silenceSkip = true,
                maxTrimMsPerEnd = 2_000L,
                measured = SilenceMeasure(leadMs = 10_000L, trailMs = 10_000L),
            ),
        )
        assertThat(r.window.startMs).isEqualTo(2_000L)
        assertThat(r.window.endMs).isEqualTo(58_000L)
    }

    @Test
    fun `silence on cue region is relative to cue bounds`() {
        val r = PlayWindowResolver.resolve(
            PlayWindowResolver.Input(
                fileDurationMs = 600_000L,
                cueStartMs = 100_000L,
                cueEndMs = 160_000L,
                silenceSkip = true,
                maxTrimMsPerEnd = 5_000L,
                measured = SilenceMeasure(leadMs = 1_000L, trailMs = 2_000L),
            ),
        )
        assertThat(r.window.startMs).isEqualTo(101_000L)
        assertThat(r.window.endMs).isEqualTo(158_000L)
    }

    @Test
    fun `measureFromPeaks finds first non-silent window`() {
        val peaks = floatArrayOf(0.001f, 0.001f, 0.5f, 0.4f)
        // -40 dB ≈ 0.01 linear; 0.001 is silent
        val lead = PlayWindowResolver.measureFromPeaks(
            windowPeaksLinear = peaks,
            windowMs = 50L,
            thresholdDb = -40f,
            fromStart = true,
        )
        assertThat(lead).isEqualTo(100L)
    }

    @Test
    fun `display mapping clamps`() {
        val w = PlayWindow(1000L, 5000L)
        assertThat(w.toAbsolute(-10)).isEqualTo(1000L)
        assertThat(w.toAbsolute(99999)).isEqualTo(5000L)
        assertThat(w.toDisplay(500L)).isEqualTo(0L)
        assertThat(w.toDisplay(3000L)).isEqualTo(2000L)
    }
}
