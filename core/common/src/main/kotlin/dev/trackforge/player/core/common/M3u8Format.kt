package dev.trackforge.player.core.common

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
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
 *
 * §20.5 ([R20-18], [R20-19]), BN-440:
 * - [parse] NFC-normalizes every path and title and percent-decodes URL-encoded paths (`%20`,
 *   UTF-8 multi-byte `%C3%A9`). Only well-formed `%HH` runs that decode to valid UTF-8 are
 *   decoded; `+` is never a space (`AC+DC.flac`) and a lone `%` is kept (`100% Pure.flac`).
 * - [write] NFC-normalizes and escapes a `%` that is followed by two hex digits as `%25`, so a
 *   file literally named `100%25.flac` survives a write/parse round trip.
 * - [exportPath] builds the exported path: root-relative for a single-root playlist,
 *   `<rootLabel>/<relPath>` when the playlist's songs span several roots.
 *
 * Resolution order, root confinement and PRIVATE rules (R20-19) belong to the importer.
 * Property and fuzz tests: `M3u8FormatPropertyTest` ([R21.3-50], Kotlin side).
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
    private val URL_SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.\\-]*://")
    private val ESCAPABLE_PERCENT = Regex("%(?=[0-9A-Fa-f]{2})")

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
                    pendingDuration = rest.substring(0, commaIndex).trim().toIntOrNull()
                    pendingTitle = nfc(rest.substring(commaIndex + 1).trim()).ifEmpty { null }
                }
                continue
            }
            if (line.startsWith("#")) continue // #EXTM3U and any other directive/comment

            entries += M3u8Entry(relPath = nfc(percentDecode(line)), durationSeconds = pendingDuration, displayTitle = pendingTitle)
            pendingDuration = null
            pendingTitle = null
        }
        return entries
    }

    fun write(entries: List<M3u8Entry>): String = buildString {
        appendLine("#EXTM3U")
        for (entry in entries) {
            if (entry.durationSeconds != null || entry.displayTitle != null) {
                val title = entry.displayTitle?.let { nfc(it).replace('\n', ' ').replace('\r', ' ') }.orEmpty()
                appendLine("#EXTINF:${entry.durationSeconds ?: -1},$title")
            }
            appendLine(escapePercent(nfc(entry.relPath)))
        }
    }

    /** §20.5 [R20-18] `#EXTINF` title: `<artist> - <title>`; just the title when there is no artist. */
    fun extinfTitle(artist: String?, title: String): String =
        if (artist.isNullOrBlank()) title else "$artist - $title"

    /**
     * §20.5 [R20-18] exported path for one entry. [singleRoot] is true when every song of *this
     * playlist* lives under one root (not the library's root count): then the path is [relPath]
     * relative to that root; otherwise `<rootLabel>/<relPath>`. Original case is kept; NFC.
     */
    fun exportPath(relPath: String, rootLabel: String, singleRoot: Boolean): String {
        val path = nfc(relPath.trimStart('/'))
        return if (singleRoot) path else nfc(rootLabel.trim('/')) + "/" + path
    }

    /** Applies [exportPath] to a playlist: [items] are (rootId, relPath) pairs in playlist order; duplicates are kept. */
    fun exportPaths(items: List<Pair<Long, String>>, rootLabels: Map<Long, String>): List<String> {
        val singleRoot = items.map { it.first }.distinct().size <= 1
        return items.map { (rootId, relPath) ->
            exportPath(relPath, rootLabels[rootId] ?: rootId.toString(), singleRoot)
        }
    }

    /** True for an entry that is a URL (`http://…`, `file://…`); R20-19 never resolves those to library files. */
    fun isUrl(entry: String): Boolean = URL_SCHEME.containsMatchIn(entry)

    /**
     * Decodes well-formed `%HH` runs as UTF-8. A run that is not valid UTF-8 is kept as written,
     * as is any `%` not followed by two hex digits. `+` is left alone.
     */
    fun percentDecode(text: String): String {
        if (text.indexOf('%') < 0) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (!isEscape(text, i)) {
                out.append(text[i])
                i++
                continue
            }
            val start = i
            val bytes = ArrayList<Byte>()
            while (isEscape(text, i)) {
                bytes += text.substring(i + 1, i + 3).toInt(16).toByte()
                i += 3
            }
            val decoded = decodeUtf8(bytes.toByteArray())
            out.append(decoded ?: text.substring(start, i))
        }
        return out.toString()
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

    private fun nfc(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)

    private fun escapePercent(path: String): String = ESCAPABLE_PERCENT.replace(path, "%25")

    private fun isEscape(text: String, i: Int): Boolean =
        i + 2 < text.length &&text[i] == '%' && isHex(text[i + 1]) && isHex(text[i + 2])

    private fun isHex(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private fun decodeUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
