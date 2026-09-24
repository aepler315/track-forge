package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class LoopEditTest {

    @Test
    fun `normalize swaps inverted A-B and clamps`() {
        val (a, b) = LoopEdit.normalize(8_000, 1_000, 10_000)
        assertThat(a).isEqualTo(1_000L)
        assertThat(b).isEqualTo(8_000L)
    }

    @Test
    fun `normalize enforces minimum length`() {
        val (a, b) = LoopEdit.normalize(100, 110, 10_000)
        assertThat(b - a).isAtLeast(LoopEdit.MIN_LENGTH_MS)
    }

    @Test
    fun `nudge A left then B right`() {
        val (a, _) = LoopEdit.nudge(1_000, 2_000, LoopEdit.Handle.A, -10, 10_000)
        assertThat(a).isEqualTo(990L)
        val (_, b) = LoopEdit.nudge(1_000, 2_000, LoopEdit.Handle.B, 10, 10_000)
        assertThat(b).isEqualTo(2_010L)
    }

    @Test
    fun `hit-test prefers the closer handle`() {
        val hit = LoopEdit.hitHandle(
            x = 10f,
            widthPx = 100f,
            visStartMs = 0,
            visEndMs = 1_000,
            aMs = 100,
            bMs = 900,
            hitPx = 20f,
        )
        assertThat(hit).isEqualTo(LoopEdit.Handle.A)
        assertThat(
            LoopEdit.hitHandle(50f, 100f, 0, 1_000, 100, 900, 8f),
        ).isNull()
        assertThat(
            LoopEdit.hitHandle(90f, 100f, 0, 1_000, 100, 900, 20f),
        ).isEqualTo(LoopEdit.Handle.B)
    }

    @Test
    fun `nudge clamps to the song bounds`() {
        val (a, _) = LoopEdit.nudge(5, 200, LoopEdit.Handle.A, -50, 10_000)
        assertThat(a).isEqualTo(0L)
        val (_, b) = LoopEdit.nudge(9_000, 9_990, LoopEdit.Handle.B, 50, 10_000)
        assertThat(b).isEqualTo(10_000L)
    }

    @Test
    fun `normalize clamps past the end`() {
        val (a, b) = LoopEdit.normalize(-100, 50_000, 10_000)
        assertThat(a).isEqualTo(0L)
        assertThat(b).isEqualTo(10_000L)
    }
}
