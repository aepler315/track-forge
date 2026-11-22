package dev.trackforge.player.core.common

/**
 * Turns text into a binary collation key: comparing two keys byte by byte (unsigned) gives the
 * collator's order. The production implementation is [IcuCollationKeyer]; tests pass ICU4J.
 */
fun interface CollationKeyer {
    fun key(text: String): ByteArray
}

/**
 * Sort keys shared by §7 ranking [R7-13], §5 album/artist identity [R5-48] and the §18.1 browse
 * sorts [R18.1-10], [R18.11-03].
 *
 * - The value sorted is the sort tag when one is present (TITLESORT / ARTISTSORT /
 *   ALBUMARTISTSORT / ALBUMSORT and the ID3/MP4 equivalents), else the displayed value.
 * - While "Ignore leading articles" (§19.8, default on) is on, a leading `The `, `A ` or `An ` is
 *   dropped from the displayed value. A sort tag is used as written: it already says where the
 *   item files (`Beatles, The`).
 * - Comparison is an ICU collator for the device locale with numeric ordering on, supplied as a
 *   [CollationKeyer].
 * - Empty values sort last. songId (or albumId/artistId) is the final tie-break in every sort;
 *   [comparator] applies it, and SQL uses `ORDER BY <keyColumn>, id`.
 *
 * [key] returns a string for the `*SortKey` columns: plain `ORDER BY` on it (SQLite BINARY
 * collation) reproduces the collator's order. The keys depend on the locale, the ICU version
 * and the articles setting, so they are derived data: recompute them when any of those change
 * (BN-432).
 */
object SortKeys {

    /** The plan's article list [R7-13]. Matched on the casefolded value, each followed by a space. */
    val DEFAULT_ARTICLES: List<String> = listOf("the", "a", "an")

    /** Stored for an empty value. `~` is above every hex digit, so empties sort last. */
    const val EMPTY_KEY = "~"

    private val HEX = "0123456789abcdef".toCharArray()
    private val WHITESPACE = Regex("\\s+")

    /** The text that gets collated: the sort tag, else the display value minus a leading article. */
    fun sortText(
        displayValue: String?,
        sortTag: String? = null,
        ignoreArticles: Boolean = true,
        articles: List<String> = DEFAULT_ARTICLES,
    ): String {
        val tag = sortTag?.trim().orEmpty()
        if (tag.isNotEmpty()) return tag
        val display = displayValue?.trim().orEmpty()
        return if (ignoreArticles) stripLeadingArticle(display, articles) else display
    }

    /**
     * Drops one leading article. The article must be a whole word followed by whitespace and by
     * something else: `The The` → `The`, `A` stays `A`, `Theory` and `A-ha` are untouched.
     */
    fun stripLeadingArticle(value: String, articles: List<String> = DEFAULT_ARTICLES): String {
        val trimmed = value.trim()
        for (article in articles) {
            if (trimmed.length <= article.length) continue
            if (!trimmed.regionMatches(0, article, 0, article.length, ignoreCase = true)) continue
            if (!trimmed[article.length].isWhitespace()) continue
            val rest = trimmed.substring(article.length).trimStart()
            if (rest.isNotEmpty()) return rest
        }
        return trimmed
    }

    /** Storable sort key for one field; see the class comment. */
    fun key(
        displayValue: String?,
        keyer: CollationKeyer,
        sortTag: String? = null,
        ignoreArticles: Boolean = true,
        articles: List<String> = DEFAULT_ARTICLES,
    ): String {
        val text = sortText(displayValue, sortTag, ignoreArticles, articles).replace(WHITESPACE, " ")
        if (text.isEmpty()) return EMPTY_KEY
        val bytes = keyer.key(text)
        if (bytes.isEmpty()) return EMPTY_KEY
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX[b ushr 4]
            out[i * 2 + 1] = HEX[b and 0x0F]
        }
        return String(out)
    }

    /** Orders by stored key, then by id. Matches `ORDER BY key, id` in SQL. */
    fun <T> comparator(key: (T) -> String, id: (T) -> Long): Comparator<T> =
        Comparator { a, b ->
            val byKey = key(a).compareTo(key(b))
            if (byKey != 0) byKey else id(a).compareTo(id(b))
        }
}
