package dev.trackforge.player.core.common

/**
 * Sidecar `.cue` sheet parser (§5 MUST). Supports UTF-8 and Windows-1252 via [decodeCueBytes].
 * Embedded FLAC CUESHEET is native/TagLib work — this path covers FILE/TRACK/INDEX sheets.
 *
 * INDEX times are MM:SS:FF where FF is 1/75 s CD frames.
 */
data class CueTrack(
    /** 1-based TRACK number from the sheet. */
    val number: Int,
    val title: String?,
    val performer: String?,
    val startMs: Long,
    /** Exclusive end; null until resolved against the next track or source duration. */
    val endMs: Long? = null,
    /** The FILE entry this TRACK belongs to (null when the sheet has no FILE line before it). */
    val fileName: String? = null,
)

data class CueSheet(
    /** The first FILE entry (the only one for a single-FILE sheet). */
    val fileName: String?,
    val performer: String?,
    val title: String?,
    val tracks: List<CueTrack>,
    /**
     * Every distinct FILE entry, in sheet order. More than one = a multi-FILE sheet, which §5
     * R5-38 routes to Health as a broken cue until multi-FILE overlay is supported.
     */
    val fileNames: List<String> = listOfNotNull(fileName),
)

object CueSheetParser {

    fun parse(text: String): CueSheet {
        var fileName: String? = null
        val fileNames = mutableListOf<String>()
        var sheetPerformer: String? = null
        var sheetTitle: String? = null
        val tracks = mutableListOf<MutableTrack>()
        var current: MutableTrack? = null

        // A UTF-8 BOM decodes to U+FEFF, which would otherwise hide the first command.
        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("REM ", ignoreCase = true)) continue

            when {
                line.startsWith("FILE ", ignoreCase = true) -> {
                    val name = extractQuoted(line.removePrefixIgnoreCase("FILE ").trim())
                        ?: line.removePrefixIgnoreCase("FILE ").trim().substringBefore(' ')
                    fileName = name
                    if (fileNames.none { it.equals(name, ignoreCase = true) }) fileNames += name
                }
                line.startsWith("PERFORMER ", ignoreCase = true) -> {
                    val value = extractQuoted(line.removePrefixIgnoreCase("PERFORMER ").trim())
                    if (current != null) current.performer = value else sheetPerformer = value
                }
                line.startsWith("TITLE ", ignoreCase = true) -> {
                    val value = extractQuoted(line.removePrefixIgnoreCase("TITLE ").trim())
                    if (current != null) current.title = value else sheetTitle = value
                }
                line.startsWith("TRACK ", ignoreCase = true) -> {
                    current?.let { tracks += it }
                    val rest = line.removePrefixIgnoreCase("TRACK ").trim()
                    val number = rest.substringBefore(' ').toIntOrNull() ?: (tracks.size + 1)
                    current = MutableTrack(number = number, fileName = fileName)
                }
                line.startsWith("INDEX ", ignoreCase = true) -> {
                    val rest = line.removePrefixIgnoreCase("INDEX ").trim()
                    val parts = rest.split(Regex("\\s+"))
                    if (parts.size >= 2 && (parts[0] == "01" || parts[0].toIntOrNull() == 1)) {
                        val ms = parseIndexTime(parts[1])
                        if (ms != null) {
                            current?.startMs = ms
                        }
                    }
                }
            }
        }
        current?.let { tracks += it }

        // Resolve endMs from the next track start within the same FILE; the last track of a
        // FILE ends at that file's end (resolved later against its duration).
        val resolved = tracks.mapIndexed { index, t ->
            val end = tracks.getOrNull(index + 1)?.takeIf { it.fileName == t.fileName }?.startMs
            CueTrack(
                number = t.number,
                title = t.title,
                performer = t.performer ?: sheetPerformer,
                startMs = t.startMs,
                endMs = end,
                fileName = t.fileName,
            )
        }

        return CueSheet(
            fileName = fileNames.firstOrNull(),
            performer = sheetPerformer,
            title = sheetTitle,
            tracks = resolved,
            fileNames = fileNames,
        )
    }

    /**
     * Decode cue file bytes: try UTF-8; if replacement chars appear (malformed), Windows-1252.
     */
    fun decodeCueBytes(bytes: ByteArray): String {
        val asUtf8 = bytes.toString(Charsets.UTF_8)
        if ('\uFFFD' !in asUtf8) return asUtf8.removePrefix("\uFEFF")
        return bytes.toString(charset("windows-1252"))
    }

    /** MM:SS:FF → milliseconds (FF = 1/75 s). */
    fun parseIndexTime(token: String): Long? {
        val parts = token.split(':')
        if (parts.size != 3) return null
        val mm = parts[0].toLongOrNull() ?: return null
        val ss = parts[1].toLongOrNull() ?: return null
        val ff = parts[2].toLongOrNull() ?: return null
        if (ss !in 0..59 || ff !in 0..74) return null
        return ((mm * 60 + ss) * 1000L) + (ff * 1000L / 75L)
    }

    private fun extractQuoted(s: String): String? {
        if (s.startsWith('"')) {
            val end = s.indexOf('"', 1)
            if (end > 1) return s.substring(1, end)
        }
        return null
    }

    private fun String.removePrefixIgnoreCase(prefix: String): String =
        if (startsWith(prefix, ignoreCase = true)) substring(prefix.length) else this

    private data class MutableTrack(
        val number: Int,
        var title: String? = null,
        var performer: String? = null,
        var startMs: Long = 0L,
        val fileName: String? = null,
    )
}
