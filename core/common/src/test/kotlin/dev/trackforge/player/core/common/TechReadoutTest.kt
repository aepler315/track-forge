package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TechReadoutTest {

    @Test
    fun `spec example flac 24 96 with eq rg and tempo`() {
        assertThat(
            TechReadout.line(
                codec = "FLAC",
                sourceBitDepth = 24,
                sourceHz = 96_000,
                outputBitDepth = 24,
                outputHz = 96_000,
                eq = true,
                rg = true,
                tempoRatio = 0.85f,
            ),
        ).isEqualTo("FLAC 24/96 → 24/96 · EQ · RG · ×0.85")
    }

    @Test
    fun `omits processors and tempo at unity`() {
        assertThat(
            TechReadout.line(
                codec = "FLAC",
                sourceBitDepth = 16,
                sourceHz = 44_100,
                outputBitDepth = null,
                outputHz = null,
                eq = false,
                rg = false,
                tempoRatio = 1f,
            ),
        ).isEqualTo("FLAC 16/44.1 → 16/44.1")
    }

    @Test
    fun `empty when nothing to show`() {
        assertThat(
            TechReadout.line(null, null, null, null, null, eq = false, rg = false, tempoRatio = 1f),
        ).isEmpty()
    }

    @Test
    fun `khz and tempo formatting`() {
        assertThat(TechReadout.khz(48_000)).isEqualTo("48")
        assertThat(TechReadout.khz(44_100)).isEqualTo("44.1")
        assertThat(TechReadout.formatTempo(1.5f)).isEqualTo("1.5")
        assertThat(TechReadout.formatTempo(0.85f)).isEqualTo("0.85")
    }
}
