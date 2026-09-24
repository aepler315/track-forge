package dev.trackforge.player.core.common

/**
 * §15 LRC: line-level sync. Enhanced (word-level) tags are parsed but stripped so
 * rendering stays one timestamp per line. [offset] header is baked into [startMs].
 */
data class LyricsLine(
    val startMs: Long,
    val text: String,
)

data class ParsedLyrics(
    val lines: List<LyricsLine>,
    val synced: Boolean,
    /** Header offset already applied to [lines]; kept for diagnostics. */
    val fileOffsetMs: Long = 0,
)

object LrcParser {

    private val TIMESTAMP = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val WORD_TS = Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")
    private val OFFSET = Regex("""\[offset:([+-]?\d+)]""", RegexOption.IGNORE_CASE)

    fun parse(body: String): ParsedLyrics {
        if (body.isBlank()) return ParsedLyrics(emptyList(), synced = false)
        var fileOffset = 0L
        val collected = mutableListOf<LyricsLine>()
        for (raw in body.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val offsetMatch = OFFSET.matchEntire(line)
            if (offsetMatch != null) {
                fileOffset = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                continue
            }
            val stamps = TIMESTAMP.findAll(line).toList()
            if (stamps.isEmpty()) continue
            val text = WORD_TS.replace(TIMESTAMP.replace(line, ""), "").trim()
            for (m in stamps) {
                val ms = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: continue
                collected += LyricsLine(startMs = (ms - fileOffset).coerceAtLeast(0L), text = text)
            }
        }
        if (collected.isEmpty()) {
            val plain = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
                .filterNot { it.startsWith("[") && it.endsWith("]") }
                .toList()
            return ParsedLyrics(
                lines = plain.map { LyricsLine(0, it) },
                synced = false,
            )
        }
        return ParsedLyrics(collected.sortedBy { it.startMs }, synced = true, fileOffsetMs = fileOffset)
    }

    /**
     * Index of the line that should be highlighted at [positionMs] plus per-song [offsetMs].
     * -1 when nothing has started yet or the lyrics are unsynced.
     */
    fun activeIndex(lines: List<LyricsLine>, positionMs: Long, offsetMs: Long, synced: Boolean): Int {
        if (!synced || lines.isEmpty()) return -1
        val t = positionMs + offsetMs
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].startMs <= t) idx = i else break
        }
        return idx
    }

    private fun toMs(mm: String, ss: String, frac: String): Long? {
        val minutes = mm.toLongOrNull() ?: return null
        val seconds = ss.toLongOrNull() ?: return null
        val fracMs = when {
            frac.isEmpty() -> 0L
            frac.length == 1 -> frac.toLong() * 100L
            frac.length == 2 -> frac.toLong() * 10L
            else -> frac.take(3).toLong()
        }
        return minutes * 60_000L + seconds * 1_000L + fracMs
    }
}
