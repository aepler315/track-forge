package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MetronomeTest {

    @Test
    fun `120 bpm 4-4 accents on bar starts`() {
        val grid = Metronome.grid(120f, beatsPerBar = 4)
        assertThat(grid.beatMs).isWithin(0.1f).of(500f)
        assertThat(grid.isAccent(0)).isTrue()
        assertThat(grid.isAccent(500)).isFalse()
        assertThat(grid.isAccent(2_000)).isTrue()
        assertThat(grid.beatIndex(1_250)).isEqualTo(2)
    }

    @Test
    fun `count-in one bar at 120 is two seconds`() {
        val grid = Metronome.grid(120f, beatsPerBar = 4)
        assertThat(grid.countInBeats(1)).isEqualTo(4)
        assertThat(grid.countInDurationMs(1)).isEqualTo(2_000L)
        assertThat(grid.countInDurationMs(0)).isEqualTo(0L)
    }

    @Test
    fun `offset shifts the grid`() {
        val grid = Metronome.grid(120f, beatsPerBar = 4, downbeatOffsetMs = 250)
        assertThat(grid.isAccent(250)).isTrue()
        assertThat(grid.isAccent(0)).isFalse()
    }
}
