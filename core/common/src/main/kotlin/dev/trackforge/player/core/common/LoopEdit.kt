package dev.trackforge.player.core.common

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A-B loop region edits (§11): normalize, nudge, waveform handle hit-test. */
object LoopEdit {

    enum class Handle { A, B }

    const val MIN_LENGTH_MS = 50L
    const val DEFAULT_NUDGE_MS = 10L

    fun normalize(aMs: Long, bMs: Long, durationMs: Long): Pair<Long, Long> {
        val dur = durationMs.coerceAtLeast(MIN_LENGTH_MS)
        var start = min(aMs, bMs).coerceIn(0L, dur)
        var end = max(aMs, bMs).coerceIn(0L, dur)
        if (end - start < MIN_LENGTH_MS) {
            end = (start + MIN_LENGTH_MS).coerceAtMost(dur)
            if (end - start < MIN_LENGTH_MS) {
                start = (end - MIN_LENGTH_MS).coerceAtLeast(0L)
            }
        }
        return start to end
    }

    fun nudge(
        startMs: Long,
        endMs: Long,
        handle: Handle,
        deltaMs: Long,
        durationMs: Long,
    ): Pair<Long, Long> {
        val a = if (handle == Handle.A) startMs + deltaMs else startMs
        val b = if (handle == Handle.B) endMs + deltaMs else endMs
        return normalize(a, b, durationMs)
    }

    fun hitHandle(
        x: Float,
        widthPx: Float,
        visStartMs: Long,
        visEndMs: Long,
        aMs: Long?,
        bMs: Long?,
        hitPx: Float = 18f,
    ): Handle? {
        if (widthPx <= 0f) return null
        val ax = aMs?.let { WaveformSeek.xForMs(it, widthPx, visStartMs, visEndMs) }
        val bx = bMs?.let { WaveformSeek.xForMs(it, widthPx, visStartMs, visEndMs) }
        val da = ax?.let { abs(x - it) } ?: Float.MAX_VALUE
        val db = bx?.let { abs(x - it) } ?: Float.MAX_VALUE
        return when {
            da <= hitPx && da <= db -> Handle.A
            db <= hitPx -> Handle.B
            else -> null
        }
    }
}
