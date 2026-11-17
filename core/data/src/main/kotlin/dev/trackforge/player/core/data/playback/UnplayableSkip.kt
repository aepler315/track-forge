package dev.trackforge.player.core.data.playback

/**
 * §5 R5-05 / R5-20 prepare skip: which queue row to move to when the current one cannot be
 * opened.
 */
internal object UnplayableSkip {

    /**
     * The first row after [from] for which [playable] holds, scanning forward once. Without
     * [repeatQueue] the scan stops at the queue end (rows before [from] are history and are never
     * replayed); with it the scan wraps and stops just before [from]. Null when no row qualifies
     * or [from] is not a row ([from] < 0: the current row has left the queue).
     */
    inline fun nextPlayableIndex(size: Int, from: Int, repeatQueue: Boolean, playable: (Int) -> Boolean): Int? {
        if (from !in 0 until size) return null
        for (step in 1 until size) {
            val raw = from + step
            if (raw >= size && !repeatQueue) return null
            val i = raw % size
            if (playable(i)) return i
        }
        return null
    }
}
