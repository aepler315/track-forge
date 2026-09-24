package dev.trackforge.player.core.common

import kotlin.math.roundToInt

/**
 * Tap-tempo (§11): BPM from inter-tap intervals, downbeat phase from the last
 * tap's source-time so the metronome locks to that beat.
 */
object TapTempo {

    const val MIN_BPM = 30f
    const val MAX_BPM = 300f

    data class Result(
        val bpm: Float,
        val downbeatOffsetMs: Long,
    )

    /**
     * [intervalsMs] newest-last. Uses the last 2–8 plausible gaps (200–2000 ms).
     * [lastSourceMs] is the song position of the most recent tap.
     */
    fun fromTaps(intervalsMs: List<Long>, lastSourceMs: Long, beatsPerBar: Int = 4): Result? {
        val gaps = intervalsMs.takeLast(7).filter { it in 200L..2_000L }
        if (gaps.isEmpty()) return null
        val sorted = gaps.sorted()
        val median = sorted[sorted.size / 2]
        val bpm = (60_000f / median).coerceIn(MIN_BPM, MAX_BPM)
        return Result(
            bpm = (bpm * 10f).roundToInt() / 10f,
            downbeatOffsetMs = downbeatOffsetMs(lastSourceMs, bpm, beatsPerBar),
        )
    }

    fun downbeatOffsetMs(sourceMs: Long, bpm: Float, beatsPerBar: Int): Long {
        val barMs = (60_000f / bpm.coerceIn(MIN_BPM, MAX_BPM) * beatsPerBar.coerceAtLeast(1))
            .toLong()
            .coerceAtLeast(1L)
        val t = sourceMs.coerceAtLeast(0L)
        return t % barMs
    }
}
