package dev.trackforge.player.core.common

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * §8.7 loop-wrap crossfade. Native [loop_xfade.h] is the realtime implementation;
 * this is the same math for JVM tests and SimulatedAudioEngine.
 *
 * Wrap is sample-accurate: the loop length does not grow by 5 ms. The last
 * [DURATION_MS] of the region is equal-power mixed with the first [DURATION_MS]
 * so the join is click-free. If the loop is shorter than 10 ms the window is
 * clamped to half the loop.
 */
object LoopXfade {

    const val DURATION_MS: Long = 5L

    fun frames(sampleRate: Int, loopLengthFrames: Long = Long.MAX_VALUE): Int {
        if (sampleRate <= 0) return 0
        val raw = (sampleRate.toLong() * DURATION_MS) / 1000L
        val half = (loopLengthFrames / 2L).coerceAtLeast(0L)
        return min(raw, half).toInt().coerceAtLeast(0)
    }

    /** t=0 fully outgoing, t=1 fully incoming. */
    fun gains(t: Float): Pair<Float, Float> {
        val x = t.coerceIn(0f, 1f)
        val a = x * (Math.PI.toFloat() * 0.5f)
        return cos(a) to sin(a)
    }

    /**
     * Mix [frames] of interleaved [outgoing] (near loop end) with [incoming]
     * (loop start). Writes into [outgoing]. [xfadeIndex] is the first frame's
     * offset into the 5 ms window.
     */
    fun mix(
        outgoing: FloatArray,
        incoming: FloatArray?,
        frames: Int,
        channels: Int,
        xfadeIndex: Int,
        xfadeTotal: Int,
    ) {
        if (frames <= 0 || channels <= 0 || xfadeTotal <= 0) return
        for (i in 0 until frames) {
            val (gOut, gIn) = gains((xfadeIndex + i).toFloat() / xfadeTotal.toFloat())
            for (c in 0 until channels) {
                val idx = i * channels + c
                val inc = incoming?.getOrNull(idx) ?: 0f
                val out = outgoing.getOrNull(idx) ?: continue
                outgoing[idx] = out * gOut + inc * gIn
            }
        }
    }
}
