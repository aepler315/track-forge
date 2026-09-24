package dev.trackforge.player.core.common

import kotlin.math.floor

/** Beat grid for metronome / count-in (§8.7 / §11). Clicks themselves are never stretched. */
object Metronome {

    const val DEFAULT_BPM = 120f

    data class Grid(
        val bpm: Float = DEFAULT_BPM,
        val beatsPerBar: Int = 4,
        val downbeatOffsetMs: Long = 0L,
    ) {
        val beatMs: Float
            get() = 60_000f / bpm.coerceIn(TapTempo.MIN_BPM, TapTempo.MAX_BPM)

        fun beatIndex(sourceMs: Long): Int {
            val x = sourceMs - downbeatOffsetMs
            if (x < 0) return -1
            return floor(x / beatMs).toInt()
        }

        fun isAccent(sourceMs: Long): Boolean {
            val i = beatIndex(sourceMs)
            if (i < 0) return false
            return i % beatsPerBar.coerceAtLeast(1) == 0
        }

        fun countInDurationMs(bars: Int): Long {
            val b = bars.coerceIn(0, 8)
            if (b <= 0) return 0L
            return (b * beatsPerBar.coerceAtLeast(1) * beatMs).toLong()
        }

        fun countInBeats(bars: Int): Int =
            bars.coerceIn(0, 8) * beatsPerBar.coerceAtLeast(1)
    }

    fun grid(bpm: Float, beatsPerBar: Int = 4, downbeatOffsetMs: Long = 0L): Grid {
        val resolved = if (bpm > 1f) bpm else DEFAULT_BPM
        return Grid(bpm = resolved, beatsPerBar = beatsPerBar.coerceIn(1, 16), downbeatOffsetMs = downbeatOffsetMs)
    }
}
