package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TapTempoTest {

    @Test
    fun `120 bpm from 500 ms gaps`() {
        val result = TapTempo.fromTaps(listOf(500, 500, 500, 500), lastSourceMs = 2_000, beatsPerBar = 4)
        assertThat(result).isNotNull()
        assertThat(result!!.bpm).isWithin(0.5f).of(120f)
        assertThat(result.downbeatOffsetMs).isEqualTo(0L)
    }

    @Test
    fun `downbeat offset is the tap phase inside the bar`() {
        val result = TapTempo.fromTaps(listOf(500, 500), lastSourceMs = 2_500, beatsPerBar = 4)
        assertThat(result).isNotNull()
        // 4/4 at 120 bpm → 2000 ms bar; 2500 % 2000 = 500
        assertThat(result!!.downbeatOffsetMs).isEqualTo(500L)
    }

    @Test
    fun `ignores implausible gaps`() {
        assertThat(TapTempo.fromTaps(listOf(50, 10_000), lastSourceMs = 0)).isNull()
    }
}
