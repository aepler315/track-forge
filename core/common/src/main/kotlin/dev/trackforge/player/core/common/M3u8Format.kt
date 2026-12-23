package dev.trackforge.player.core.common

import java.text.Normalizer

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

    const val MIME_TYPE = "audio/x-mpegurl"
    const val EXTENSION = ".m3u8"

    /** SAF OpenDocument types — many providers report playlists as octet-stream or text/plain. */
    val OPEN_MIME_TYPES: Array<String> = arrayOf(
        MIME_TYPE,
        "application/vnd.apple.mpegurl",
        "audio/mpegurl",
        "application/x-mpegurl",
        "text/plain",
        "*/*",
    )

    private val UNSAFE_FILE_CHARS = Regex("[\\\\/:*?\"<>|]")

    fun parse(content: String): List<M3u8Entry> {
        val entries = mutableListOf<M3u8Entry>()
        var pendingDuration: Int? = null
        var pendingTitle: String? = null

        for (rawLine in content.removePrefix("\uFEFF").lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#EXTINF:")) {
                val rest = line.removePrefix("#EXTINF:")
                val commaIndex = rest.indexOf(',')
                if (commaIndex >= 0) {
                    // A negative duration is EXTM3U's "unknown" (write() emits -1 for it).
                    pendingDuration = rest.substring(0, commaIndex).trim().toIntOrNull()?.takeIf { it >= 0 }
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
                appendLine("#EXTINF:${entry.durationSeconds ?: -1},${singleLine(nfc(entry.displayTitle.orEmpty()))}")
            }
            appendLine(singleLine(nfc(entry.relPath)))
        }
    }

    /**
     * Export path of one entry [R20-18]: a single-root playlist writes paths relative to that
     * root; a playlist that spans roots writes `<rootLabel>/<relPath>`. Original case, NFC,
     * forward slashes.
     */
    fun exportPath(rootLabel: String, relPath: String, multiRoot: Boolean): String {
        val rel = nfc(relPath).replace('\\', '/').trimStart('/')
        if (!multiRoot) return rel
        val label = nfc(rootLabel).replace('/', '_').replace('\\', '_').trim()
        return if (label.isEmpty()) rel else "$label/$rel"
    }

    /** `#EXTINF` display text [R20-18]: `<artist> - <title>`, or the title alone. */
    fun extInfTitle(artist: String?, title: String): String {
        val a = artist?.trim().orEmpty()
        return if (a.isEmpty()) title.trim() else "$a - ${title.trim()}"
    }

    /** Whole seconds for `#EXTINF`, rounded; null (written as -1) when unknown. */
    fun extInfSeconds(durationMs: Long?): Int? =
        durationMs?.takeIf { it > 0 }?.let { ((it + 500) / 1000).toInt() }

    /**
     * The paths to try for one imported entry, most literal first [R20-19]: the entry as
     * written, then its URL-decoded form. Both are NFC with forward slashes, a leading `./` and
     * a `file://` scheme removed. The literal form goes first so a file really named
     * `100%25.flac` still resolves. Empty for other URL schemes, which never resolve.
     */
    fun importPathCandidates(entryPath: String): List<String> {
        val trimmed = entryPath.trim()
        if (trimmed.isEmpty()) return emptyList()
        val scheme = URL_SCHEME.find(trimmed)?.groupValues?.get(1)?.lowercase()
        val isFileUrl = scheme == "file"
        // One letter before the colon is a Windows drive (C:\Music), not a scheme.
        if (scheme != null && !isFileUrl && scheme.length > 1) return emptyList()
        val body = if (isFileUrl) trimmed.substring(trimmed.indexOf(':') + 1).removePrefix("//") else trimmed
        val literal = cleanPath(body)
        val decoded = percentDecode(body)?.let(::cleanPath)
        return listOfNotNull(
            literal.takeIf { it.isNotEmpty() && !isFileUrl },
            decoded?.takeIf { it.isNotEmpty() },
            literal.takeIf { it.isNotEmpty() && isFileUrl },
        ).distinct()
    }

    /**
     * Decodes `%XX` escapes as UTF-8. Null when the text has no escape, has a `%` that is not
     * followed by two hex digits, or decodes to invalid UTF-8: such a `%` is a literal one.
     * `+` is left alone (it means a space only in query strings).
     */
    fun percentDecode(text: String): String? {
        if ('%' !in text) return null
        val out = java.io.ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '%') {
                if (i + 2 > text.lastIndex) return null
                val hi = Character.digit(text[i + 1], 16)
                val lo = Character.digit(text[i + 2], 16)
                if (hi < 0 || lo < 0) return null
                out.write(hi * 16 + lo)
                i += 3
            } else {
                val end = text.indexOf('%', i).let { if (it < 0) text.length else it }
                out.write(text.substring(i, end).toByteArray(Charsets.UTF_8))
                i = end
            }
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        return try {
            decoder.decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            null
        }
    }

    private val URL_SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    private val LINE_BREAKS = Regex("[\\r\\n]+")

    private fun nfc(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)

    /** A line break inside a path or title would split the entry on re-import. */
    private fun singleLine(text: String): String = text.replace(LINE_BREAKS, " ")

    private fun cleanPath(path: String): String {
        var p = nfc(path).replace('\\', '/')
        while (p.startsWith("./")) p = p.substring(2)
        return p
    }

    /** Playlist title from a SAF display name (`Road Trip.m3u8` → `Road Trip`). */
    fun playlistNameFromFileName(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        val withoutExt = when {
            base.endsWith(".m3u8", ignoreCase = true) -> base.dropLast(5)
            base.endsWith(".m3u", ignoreCase = true) -> base.dropLast(4)
            else -> base
        }
        return PracticeName.normalize(withoutExt, "Playlist")
    }

    /** Suggested CreateDocument name; strips path separators so SAF gets a single path segment. */
    fun exportFileName(playlistName: String): String {
        val safe = UNSAFE_FILE_CHARS.replace(playlistName, "_").trim()
        val base = PracticeName.normalize(safe, "Playlist")
        return if (base.endsWith(EXTENSION, ignoreCase = true)) base else base + EXTENSION
    }
}
