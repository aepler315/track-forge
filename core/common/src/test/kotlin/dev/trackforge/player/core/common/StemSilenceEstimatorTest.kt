package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class StemSilenceEstimatorTest {

    @Test
    fun `activeMs subtracts lead and trail`() {
        assertThat(StemSilenceEstimator.activeMs(180_000, 90_000, 80_000)).isEqualTo(10_000)
    }

    @Test
    fun `estimatedSavings proportional to silence fraction`() {
        // Half silence → about half the file.
        val save = StemSilenceEstimator.estimatedSavingsBytes(
            fileSizeBytes = 10_000_000,
            durationMs = 100_000,
            leadMs = 40_000,
            trailMs = 10_000,
        )
        assertThat(save).isEqualTo(5_000_000)
    }

    @Test
    fun `zero duration yields zero savings`() {
        assertThat(
            StemSilenceEstimator.estimatedSavingsBytes(5_000_000, 0, 1000, 1000),
        ).isEqualTo(0)
    }
}
