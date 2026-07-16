package dev.trackforge.player.core.common

/**
 * Pure helpers for stem silence audit math (no I/O).
 *
 * [estimatedSavingsBytes] is proportional to (lead+trail)/duration × fileSize —
 * advisory only; real savings depend on codec framing and whether the user re-encodes.
 */
object StemSilenceEstimator {

    fun activeMs(durationMs: Long, leadMs: Long, trailMs: Long): Long {
        val d = durationMs.coerceAtLeast(0L)
        val l = leadMs.coerceIn(0L, d)
        val t = trailMs.coerceIn(0L, d - l)
        return (d - l - t).coerceAtLeast(0L)
    }

    fun estimatedSavingsBytes(
        fileSizeBytes: Long,
        durationMs: Long,
        leadMs: Long,
        trailMs: Long,
    ): Long {
        if (fileSizeBytes <= 0L || durationMs <= 0L) return 0L
        val silent = (leadMs + trailMs).coerceIn(0L, durationMs)
        if (silent <= 0L) return 0L
        // Leave a floor so "all silence" still reports almost the whole file.
        val ratio = silent.toDouble() / durationMs.toDouble()
        return (fileSizeBytes * ratio).toLong().coerceIn(0L, fileSizeBytes)
    }

    /** Human summary markdown for a scan result set. */
    fun toMarkdown(
        thresholdDb: Float,
        maxTrimMs: Long,
        updatedAtEpochMs: Long,
        totalSavingsBytes: Long,
        entryLines: List<String>,
    ): String = buildString {
        appendLine("# TrackForge stem silence audit")
        appendLine()
        appendLine("- Updated: $updatedAtEpochMs")
        appendLine("- Threshold: ${"%.1f".format(thresholdDb)} dB")
        appendLine("- Max trim / end: ${maxTrimMs} ms")
        appendLine("- Estimated reclaimable: ${formatBytes(totalSavingsBytes)}")
        appendLine()
        appendLine("| Path | Lead | Trail | Active | Est. save |")
        appendLine("|---|---:|---:|---:|---:|")
        entryLines.forEach { appendLine(it) }
        appendLine()
        appendLine("_Advisory only — confirm before trimming files._")
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1_000_000_000.0)
        bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
        bytes >= 1_000 -> "%.0f KB".format(bytes / 1_000.0)
        else -> "$bytes B"
    }
}
