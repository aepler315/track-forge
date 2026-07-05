package dev.trackforge.player.core.common

/** One line of a parsed/written m3u8 playlist (§20 — exported playlists are .m3u8 files under a playlists directory). */
data class M3u8Entry(
    val relPath: String,
    val durationSeconds: Int? = null,
    val displayTitle: String? = null,
)

/**
 * Extended-M3U read/write, operating on in-memory text — no file I/O here. Callers (SAF-backed
 * in the app) read/write the actual bytes; this only knows the text format.
 */
object M3u8Format {

    fun parse(content: String): List<M3u8Entry> {
        val entries = mutableListOf<M3u8Entry>()
        var pendingDuration: Int? = null
        var pendingTitle: String? = null

        for (rawLine in content.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#EXTINF:")) {
                val rest = line.removePrefix("#EXTINF:")
                val commaIndex = rest.indexOf(',')
                if (commaIndex >= 0) {
                    pendingDuration = rest.substring(0, commaIndex).trim().toIntOrNull()
                    pendingTitle = rest.substring(commaIndex + 1).trim().ifEmpty { null }
                }
                continue
            }
            if (line.startsWith("#")) continue // #EXTM3U and any other directive/comment

            entries += M3u8Entry(relPath = line, durationSeconds = pendingDuration, displayTitle = pendingTitle)
            pendingDuration = null
            pendingTitle = null
        }
        return entries
    }

    fun write(entries: List<M3u8Entry>): String = buildString {
        appendLine("#EXTM3U")
        for (entry in entries) {
            if (entry.durationSeconds != null || entry.displayTitle != null) {
                appendLine("#EXTINF:${entry.durationSeconds ?: -1},${entry.displayTitle.orEmpty()}")
            }
            appendLine(entry.relPath)
        }
    }
}
