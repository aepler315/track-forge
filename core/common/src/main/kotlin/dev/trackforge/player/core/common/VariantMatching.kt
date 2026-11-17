package dev.trackforge.player.core.common

import java.text.Normalizer

/**
 * §6 variant/stem matching key computation. `relPath` is always relative to a root's own
 * tree URI (a main root, the instrumental root, or the stems root) — the root's own directory
 * name (e.g. "Artists", "Instrumentals", "Stems") is therefore never itself a path segment here;
 * each root type is its own SAF tree per §4/§19.1, not a subfolder scanned out of a shared parent.
 */
object VariantMatching {

    val DEFAULT_INSTRUMENTAL_SUFFIXES = listOf(" (Instrumental)")
    val DEFAULT_STEMS_SUFFIXES = listOf(" (Stems)")

    private val LEADING_TRACK_NUMBER = Regex("""^\d{1,3}[\s.\-_]+""")
    private val TRAILING_PARENTHETICAL = Regex("""\s\(([^()]+)\)$""")
    private val WHITESPACE_RUN = Regex("""\s+""")

    /**
     * normKey for a path relative to a root. [suffixes] is tried at every segment (directories
     * and the final filename-stem alike, per §6); at most one suffix is stripped per segment.
     *
     * [stripLastSegmentExtension] must be false when [relPath] names a *directory* (the stems
     * match target, §6) — a directory name has no real extension, and stripping "everything
     * after the last dot" would truncate any title containing a period (e.g. "Mr. Brightside")
     * at the wrong point. Leave it true (the default) for file paths, main and instrumental alike.
     */
    fun normalizeRelPath(
        relPath: String,
        suffixes: List<String> = emptyList(),
        stripLeadingTrackNumber: Boolean = false,
        stripLastSegmentExtension: Boolean = true,
    ): String {
        val segments = relPath.split('/').filter { it.isNotEmpty() }
        return segments.mapIndexed { index, segment ->
            var s = segment
            if (index == segments.lastIndex && stripLastSegmentExtension) {
                s = stripExtension(s)
            }
            s = stripOneTrailingSuffix(s, suffixes)
            if (stripLeadingTrackNumber) {
                s = s.replace(LEADING_TRACK_NUMBER, "")
            }
            normalizeSegment(s)
        }.joinToString("/")
    }

    /** NFC-normalize, casefold, collapse internal whitespace, trim (§6; does not fold diacritics — that's §7 search only). */
    fun normalizeSegment(segment: String): String {
        val nfc = Normalizer.normalize(segment, Normalizer.Form.NFC)
        return nfc.lowercase().replace(WHITESPACE_RUN, " ").trim()
    }

    /**
     * Final trailing parenthetical of a filename stem with its extension already stripped,
     * e.g. "04 Bat Country (Bass)" -> "Bass". Returns null when there's no trailing group,
     * which callers should fall back to the raw filename stem / registry alias resolution for.
     */
    fun extractStemName(fileNameWithoutExtension: String): String? =
        TRAILING_PARENTHETICAL.find(fileNameWithoutExtension)?.groupValues?.get(1)

    /**
     * Display/raw stem name from a file stem (no extension).
     * Preferred packs: `drums.flac` → `drums`.
     * Legacy packs: `04 Bat Country (Bass)` → `Bass`.
     */
    fun resolveStemRawName(fileNameWithoutExtension: String): String =
        extractStemName(fileNameWithoutExtension)
            ?: fileNameWithoutExtension.trim().ifEmpty { fileNameWithoutExtension }

    /**
     * §6 [R6-05]: the scanner's audio-extension list in §8.2 format order. The order is the
     * duplicate-main tie-break order (R6-06, §5 R5-55). BN-437.
     */
    val AUDIO_EXTENSIONS: List<String> = listOf(
        "flac", "m4a", "mp4", "wav", "aif", "aiff", "aifc", "mp3",
        "aac", "ogg", "oga", "opus", "wv", "ape", "dsf", "dff",
    )

    /**
     * Extensions the M1 scanner (`FolderScanner.AUDIO_EXTENSIONS`) also accepts that §8.2 does not
     * list. They are stripped too, so a `.wave` main and its `(Instrumental).wave` still match, but
     * they have no place in the format order (BN-437).
     */
    val EXTENSION_ALIASES: List<String> = listOf("alac", "wave")

    /** §8.2 format-order rank of [fileName]'s extension; aliases and unknown extensions rank last. */
    fun formatOrder(fileName: String): Int {
        val index = AUDIO_EXTENSIONS.indexOf(extensionOf(fileName))
        return if (index >= 0) index else AUDIO_EXTENSIONS.size
    }

    /**
     * [R6-05]: strips the final extension only when it is a §8.2 audio extension (or an alias),
     * case-insensitively. `Live 5.15.flac` → `Live 5.15`; `Live 5.15` and `cover.jpg` are kept.
     */
    fun stripExtension(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0) return fileName
        val ext = fileName.substring(dot + 1).lowercase()
        return if (ext in AUDIO_EXTENSIONS || ext in EXTENSION_ALIASES) fileName.substring(0, dot) else fileName
    }

    private fun extensionOf(fileName: String): String =
        fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()

    private fun stripOneTrailingSuffix(segment: String, suffixes: List<String>): String {
        for (suffix in suffixes) {
            val cut = segment.length - suffix.length
            if (cut > 0 && segment.regionMatches(cut, suffix, 0, suffix.length, ignoreCase = true)) {
                return segment.substring(0, cut)
            }
        }
        return segment
    }
}
