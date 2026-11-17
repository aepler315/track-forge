package dev.trackforge.player.core.settings

/** §19.12 headset-hook remap. Stored values match the registry dropdowns. */
enum class HeadsetAction {
    PLAY_PAUSE,
    NEXT,
    PREVIOUS,
    JUMP_BACK,
    VARIANT_CYCLE,
    FAVORITE,
    NONE,
    ;

    companion object {
        fun parse(raw: String, default: HeadsetAction): HeadsetAction = when (raw) {
            "play_pause" -> PLAY_PAUSE
            "next" -> NEXT
            "previous" -> PREVIOUS
            "jump_back" -> JUMP_BACK
            "variant_cycle" -> VARIANT_CYCLE
            "favorite" -> FAVORITE
            "none" -> NONE
            else -> default
        }
    }
}

enum class HeadsetGesture { SINGLE, DOUBLE, TRIPLE, LONG }

/**
 * Counts headset-hook clicks. Long-press fires on hold ≥ [longPressMs].
 * Single/double wait [multiClickWindowMs] after the last up; triple fires immediately.
 */
class HeadsetClickDecoder(
    private val multiClickWindowMs: Long = 400L,
    private val longPressMs: Long = 500L,
) {
    private var downAt: Long? = null
    private var clicks: Int = 0
    private var longFired: Boolean = false
    private var windowDeadline: Long? = null

    fun onKey(down: Boolean, nowMs: Long): HeadsetGesture? {
        if (down) {
            downAt = nowMs
            longFired = false
            return null
        }
        val start = downAt ?: return null
        downAt = null
        if (longFired) return null
        if (nowMs - start >= longPressMs) {
            clicks = 0
            windowDeadline = null
            return HeadsetGesture.LONG
        }
        clicks += 1
        if (clicks >= 3) {
            clicks = 0
            windowDeadline = null
            return HeadsetGesture.TRIPLE
        }
        windowDeadline = nowMs + multiClickWindowMs
        return null
    }

    fun onLongTick(nowMs: Long): HeadsetGesture? {
        val start = downAt ?: return null
        if (longFired || nowMs - start < longPressMs) return null
        longFired = true
        clicks = 0
        windowDeadline = null
        return HeadsetGesture.LONG
    }

    fun onWindowTick(nowMs: Long): HeadsetGesture? {
        val deadline = windowDeadline ?: return null
        if (nowMs < deadline) return null
        windowDeadline = null
        val n = clicks
        clicks = 0
        return when (n) {
            1 -> HeadsetGesture.SINGLE
            2 -> HeadsetGesture.DOUBLE
            else -> null
        }
    }

    /**
     * Earliest time at which [onLongTick] or [onWindowTick] can fire, or null when nothing is
     * pending (§21.2: the caller schedules one-shot callbacks instead of polling).
     */
    fun nextDeadline(): Long? {
        val longAt = downAt?.takeIf { !longFired }?.let { it + longPressMs }
        val window = windowDeadline
        return when {
            longAt == null -> window
            window == null -> longAt
            else -> minOf(longAt, window)
        }
    }

    fun actionFor(gesture: HeadsetGesture, single: String, double: String, triple: String, long: String): HeadsetAction =
        when (gesture) {
            HeadsetGesture.SINGLE -> HeadsetAction.parse(single, HeadsetAction.PLAY_PAUSE)
            HeadsetGesture.DOUBLE -> HeadsetAction.parse(double, HeadsetAction.NEXT)
            HeadsetGesture.TRIPLE -> HeadsetAction.parse(triple, HeadsetAction.PREVIOUS)
            HeadsetGesture.LONG -> HeadsetAction.parse(long, HeadsetAction.NONE)
        }
}
