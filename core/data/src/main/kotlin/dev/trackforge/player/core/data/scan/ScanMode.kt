package dev.trackforge.player.core.data.scan

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * §5 [R5-10] / §19.1 Quick rescan vs Full rescan.
 *
 * QUICK diffs every file by (relPath, size, mtime) against the stored row and re-reads tags only
 * for new or changed files; FULL re-reads every file's tags. Both enumerate every root, run
 * reconciliation, cue resolution and variant/stem matching.
 */
enum class ScanMode {
    QUICK,
    FULL,
    ;

    companion object {
        fun fromName(name: String?): ScanMode = entries.firstOrNull { it.name == name } ?: QUICK
    }
}

internal object ScanDiff {
    private const val MTIME_TOLERANCE_MS = 2_000L
    private const val HOUR_MS = 3_600_000L

    /**
     * §5 R5-10: a same-size file whose mtime moved by ≤ 2 s (FAT 2-second granularity) or by an
     * exact whole hour (FAT local-time/DST shift; allowed ± the same 2 s) counts as unchanged.
     */
    fun isUnchanged(storedSize: Long, storedMtime: Long, size: Long, mtime: Long): Boolean {
        if (storedSize != size) return false
        val delta = abs(mtime - storedMtime)
        if (delta <= MTIME_TOLERANCE_MS) return true
        val hours = (delta + MTIME_TOLERANCE_MS) / HOUR_MS
        return hours >= 1 && abs(delta - hours * HOUR_MS) <= MTIME_TOLERANCE_MS
    }
}

/**
 * §5 [R5-18] move detection: a row that went missing in this scan is re-pointed at a new file
 * of the same root when fileSize is equal, durationMs is within ±500 ms and the folded title +
 * artist match (filename stem when the title tag is empty). Only unique pairs (one candidate
 * each way) are applied; ambiguous ones are reported for Health relinking. No content hash.
 */
internal object MovePairing {
    const val DURATION_TOLERANCE_MS = 500L

    data class Vanished(val songId: Long, val fileSize: Long, val durationMs: Long, val key: String)
    data class Fresh(val relPath: String, val fileSize: Long, val durationMs: Long, val key: String)

    data class Result(
        /** New relPath → song id to re-point at it. */
        val moves: Map<String, Long>,
        /** New relPath → candidate song ids (more than one, or contested). */
        val ambiguous: Map<String, List<Long>>,
    )

    /** Folded title + artist key; the filename stem stands in for an empty title. */
    fun key(title: String?, artist: String?, fileName: String): String {
        val t = title?.takeIf { it.isNotBlank() } ?: fileName.substringBeforeLast('.')
        return fold(t) + "\u0000" + fold(artist.orEmpty())
    }

    private fun fold(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFC).trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    private fun matches(v: Vanished, f: Fresh): Boolean =
        v.fileSize == f.fileSize && abs(v.durationMs - f.durationMs) <= DURATION_TOLERANCE_MS && v.key == f.key

    fun pair(vanished: List<Vanished>, fresh: List<Fresh>): Result {
        if (vanished.isEmpty() || fresh.isEmpty()) return Result(emptyMap(), emptyMap())
        val candidatesByFresh = fresh.associate { f -> f.relPath to vanished.filter { matches(it, f) } }
        val freshCountByVanished = mutableMapOf<Long, Int>()
        for (list in candidatesByFresh.values) {
            for (v in list) freshCountByVanished[v.songId] = (freshCountByVanished[v.songId] ?: 0) + 1
        }
        val moves = mutableMapOf<String, Long>()
        val ambiguous = mutableMapOf<String, List<Long>>()
        for ((relPath, candidates) in candidatesByFresh) {
            when {
                candidates.isEmpty() -> Unit
                candidates.size == 1 && freshCountByVanished[candidates[0].songId] == 1 ->
                    moves[relPath] = candidates[0].songId
                else -> ambiguous[relPath] = candidates.map { it.songId }
            }
        }
        return Result(moves, ambiguous)
    }
}
