package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import kotlin.math.sqrt

class LoopXfadeTest {

    @Test
    fun `5 ms at 48 kHz is 240 frames`() {
        assertThat(LoopXfade.frames(48_000)).isEqualTo(240)
        assertThat(LoopXfade.frames(44_100)).isEqualTo(220)
    }

    @Test
    fun `short loop clamps xfade to half the length`() {
        assertThat(LoopXfade.frames(48_000, loopLengthFrames = 100)).isEqualTo(50)
        assertThat(LoopXfade.frames(48_000, loopLengthFrames = 2)).isEqualTo(1)
        assertThat(LoopXfade.frames(48_000, loopLengthFrames = 0)).isEqualTo(0)
        assertThat(LoopXfade.frames(0)).isEqualTo(0)
    }

    @Test
    fun `equal-power endpoints and midpoint`() {
        val (o0, i0) = LoopXfade.gains(0f)
        assertThat(o0).isEqualTo(1f)
        assertThat(i0).isEqualTo(0f)
        val (o1, i1) = LoopXfade.gains(1f)
        assertThat(o1).isWithin(1e-6f).of(0f)
        assertThat(i1).isWithin(1e-6f).of(1f)
        val (oMid, iMid) = LoopXfade.gains(0.5f)
        assertThat(oMid).isWithin(1e-5f).of(iMid)
        val power = oMid * oMid + iMid * iMid
        assertThat(power).isWithin(1e-5f).of(1f)
    }

    @Test
    fun `mix at t=0 keeps outgoing, t=1 is incoming`() {
        val out = floatArrayOf(0.8f, -0.4f)
        LoopXfade.mix(out, incoming = floatArrayOf(0.1f, 0.2f), frames = 1, channels = 2, xfadeIndex = 0, xfadeTotal = 10)
        assertThat(out[0]).isWithin(1e-6f).of(0.8f)
        assertThat(out[1]).isWithin(1e-6f).of(-0.4f)

        val end = floatArrayOf(0.8f, -0.4f)
        LoopXfade.mix(end, incoming = floatArrayOf(0.1f, 0.2f), frames = 1, channels = 2, xfadeIndex = 10, xfadeTotal = 10)
        assertThat(end[0]).isWithin(1e-5f).of(0.1f)
        assertThat(end[1]).isWithin(1e-5f).of(0.2f)
    }

    @Test
    fun `mid-window mix is equal-power of both sides`() {
        val buf = floatArrayOf(1f, 1f)
        LoopXfade.mix(buf, incoming = floatArrayOf(1f, 1f), frames = 1, channels = 2, xfadeIndex = 5, xfadeTotal = 10)
        // Both sides = 1, equal-power gains ≈ 0.707 → 1.414
        assertThat(buf[0]).isWithin(1e-4f).of(sqrt(0.5f) * 2f)
    }
}
