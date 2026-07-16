package dev.trackforge.player.core.common

/**
 * Absolute file-time play region for prepare/EOS (§5 cue + §9 silence skip).
 *
 * Engine positions are absolute (file ms). UI/session positions are relative to
 * [startMs] so seekbars start at 0 for cue children and silence-trimmed tracks.
 */
data class PlayWindow(
    /** Inclusive absolute start (seek target for "0:00" in the UI). */
    val startMs: Long,
    /** Exclusive absolute end (engine duration / EOS). */
    val endMs: Long,
) {
    val displayDurationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)

    fun toAbsolute(displayMs: Long): Long =
        (startMs + displayMs.coerceAtLeast(0L)).coerceIn(startMs, endMs.coerceAtLeast(startMs))

    fun toDisplay(absoluteMs: Long): Long =
        (absoluteMs - startMs).coerceIn(0L, displayDurationMs)

    companion object {
        fun full(durationMs: Long): PlayWindow {
            val d = durationMs.coerceAtLeast(0L)
            return PlayWindow(0L, d)
        }
    }
}

data class SilenceMeasure(
    /** Leading silence length from the start of the analyzed region (ms). */
    val leadMs: Long = 0L,
    /** Trailing silence length before the end of the analyzed region (ms). */
    val trailMs: Long = 0L,
)

/**
 * Resolves cue sheet bounds + optional silence trim into a [PlayWindow].
 *
 * Silence skip only trims within the cue (or full-file) region, capped by
 * [maxTrimMsPerEnd] at each end.
 */
object PlayWindowResolver {

    data class Input(
        val fileDurationMs: Long,
        val cueStartMs: Long? = null,
        val cueEndMs: Long? = null,
        val silenceSkip: Boolean = false,
        val maxTrimMsPerEnd: Long = 5_000L,
        val measured: SilenceMeasure? = null,
        /**
         * Resume / seek position in **display** (relative) coordinates.
         * 0 = start of the playable region.
         */
        val displayStartMs: Long = 0L,
    )

    data class Result(
        val window: PlayWindow,
        /** Absolute seek used for prepare. */
        val absoluteStartMs: Long,
    )

    fun resolve(input: Input): Result {
        val fileDur = input.fileDurationMs.coerceAtLeast(0L)
        var regionStart = input.cueStartMs?.coerceAtLeast(0L) ?: 0L
        var regionEnd = input.cueEndMs?.takeIf { it > 0 } ?: fileDur
        if (fileDur > 0) {
            regionStart = regionStart.coerceIn(0L, fileDur)
            regionEnd = regionEnd.coerceIn(regionStart, fileDur)
        } else if (regionEnd < regionStart) {
            regionEnd = regionStart
        }

        var start = regionStart
        var end = regionEnd
        val regionLen = (end - start).coerceAtLeast(0L)

        if (input.silenceSkip && regionLen > 0) {
            val maxTrim = input.maxTrimMsPerEnd.coerceAtLeast(0L)
            val cap = minOf(maxTrim, regionLen / 2)
            val lead = (input.measured?.leadMs ?: 0L).coerceIn(0L, cap)
            val trail = (input.measured?.trailMs ?: 0L).coerceIn(0L, cap)
            // Leave at least 100 ms of audio if possible.
            val maxTotalTrim = (regionLen - 100L).coerceAtLeast(0L)
            var l = lead
            var t = trail
            if (l + t > maxTotalTrim) {
                val scale = maxTotalTrim.toDouble() / (l + t).toDouble()
                l = (l * scale).toLong()
                t = (t * scale).toLong()
            }
            start = regionStart + l
            end = regionEnd - t
            if (end < start) end = start
        }

        val window = PlayWindow(start, end)
        val absoluteStart = window.toAbsolute(input.displayStartMs)
        return Result(window = window, absoluteStartMs = absoluteStart)
    }

    /**
     * Infer lead/trail silence from peak levels of fixed windows (pure helper for tests
     * and non-MediaCodec analyzers). [windowPeaksLinear] are linear peak values 0..1
     * for consecutive windows covering the scan region from the start (or end for trail).
     */
    fun measureFromPeaks(
        windowPeaksLinear: FloatArray,
        windowMs: Long,
        thresholdDb: Float,
        fromStart: Boolean,
    ): Long {
        if (windowPeaksLinear.isEmpty() || windowMs <= 0) return 0L
        val thresholdLin = dbToLin(thresholdDb)
        if (fromStart) {
            var silent = 0L
            for (p in windowPeaksLinear) {
                if (p > thresholdLin) break
                silent += windowMs
            }
            return silent
        } else {
            var silent = 0L
            for (i in windowPeaksLinear.indices.reversed()) {
                if (windowPeaksLinear[i] > thresholdLin) break
                silent += windowMs
            }
            return silent
        }
    }

    fun dbToLin(db: Float): Float = Math.pow(10.0, db / 20.0).toFloat()
}
