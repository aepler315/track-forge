package dev.trackforge.player.core.common

import java.text.Collator
import java.util.Locale

/**
 * Sort keys for alphabetical sorts and the fast-scroll index: §5 [R5-48], §7 [R7-13],
 * §18.1 [R18.1-10], §18.11 [R18.11-03], §18.10 R18.10-02, §19.8 R19.8-03. Tested by the
 * §21.3 [R21.3-27] sort-order suite (`SortKeysTest`). BN-431, BN-432.
 *
 * Rules:
 * - the sort tag (TITLESORT / ARTISTSORT / ALBUMARTISTSORT / ALBUMSORT, ID3 TSOT / TSOP / TSO2 /
 *   TSOA, MP4 sonm / soar / soaa / soal) when present and not blank, used as tagged;
 * - otherwise the display value, with one leading article stripped while "Ignore leading
 *   articles" (§19.8, default on) is on. Only a whole article followed by a space is stripped, and
 *   never when nothing would remain (`The` stays `The`, `A-ha` is not touched);
 * - compared with the locale's collator at primary strength (case- and accent-insensitive, per
 *   R18.10-02 "case and diacritic folding"), with numeric ordering (`Track 2` < `Track 10`);
 * - empty values sort after every non-empty value;
 * - the row id (songId, albumId, artistId) is the final tie-break: [compare] / [comparator].
 *
 * [key] returns a string that can be stored in a TEXT sort-key column (`songs.titleSortKey` …):
 * plain BINARY (`memcmp`) ordering of two keys equals collator ordering of the two values, with
 * empty values last. It is never empty and never null, so `ORDER BY key, id` needs no NULLS LAST.
 * Keys depend on the locale and the article setting; a change to either needs the background
 * recompute (R18.10-02).
 *
 * Numeric ordering: each run of ASCII digits is rewritten before collation as its digit count
 * (two digits) followed by the digits without leading zeros, so a longer number sorts after a
 * shorter one and equal-length numbers compare digit by digit. ICU's own numeric collation
 * (`RuleBasedCollator.setNumericCollation`) is not used because `android.icu` cannot run in JVM
 * unit tests, and the tested path must be the production path. On Android, `java.text.Collator`
 * is backed by ICU for the device locale (BN-431).
 *
 * Thread safety: an instance is safe to share; each call clones the collator.
 */
class SortKeys(
    locale: Locale = Locale.getDefault(),
    /** Stripped (case-insensitively) when [ignoreLeadingArticles] is on. See [articlesFor]. */
    private val articles: List<String> = articlesFor(locale),
    private val ignoreLeadingArticles: Boolean = true,
) {
    private val prototype: Collator = Collator.getInstance(locale).apply {
        strength = Collator.PRIMARY
        decomposition = Collator.CANONICAL_DECOMPOSITION
    }

    /** The text that is collated: sort tag if present, else the display value minus its article. */
    fun sortText(displayValue: String?, sortTag: String? = null): String {
        val tag = sortTag?.trim().orEmpty()
        if (tag.isNotEmpty()) return tag
        val display = displayValue?.trim().orEmpty()
        return if (ignoreLeadingArticles) stripLeadingArticle(display, articles) else display
    }

    /** Storable key: BINARY order of keys == collator order of values; empty values last. */
    fun key(displayValue: String?, sortTag: String? = null): String {
        val text = sortText(displayValue, sortTag)
        if (text.isEmpty()) return EMPTY_KEY
        val bytes = (prototype.clone() as Collator).getCollationKey(numericPad(text)).toByteArray()
        val out = StringBuilder(1 + bytes.size * 2)
        out.append(NON_EMPTY_PREFIX)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return out.toString()
    }

    /** Fast-scroll section letter (§18.11): first character of the sort text, upper-cased; `#` for digits/symbols/empty. */
    fun sectionLabel(displayValue: String?, sortTag: String? = null): String {
        val text = SearchText.fold(sortText(displayValue, sortTag))
        val first = text.firstOrNull() ?: return "#"
        return if (first.isLetter()) first.uppercaseChar().toString() else "#"
    }

    /** Collator order of two values, empty last, then [idA] vs [idB]. */
    fun compare(
        displayA: String?,
        idA: Long,
        displayB: String?,
        idB: Long,
        sortTagA: String? = null,
        sortTagB: String? = null,
    ): Int {
        val byKey = key(displayA, sortTagA).compareTo(key(displayB, sortTagB))
        return if (byKey != 0) byKey else idA.compareTo(idB)
    }

    /**
     * Comparator over any row: [display] and [sortTag] select the field, [id] the final tie-break.
     * Keys are computed once per row per sort.
     */
    fun <T> comparator(
        display: (T) -> String?,
        sortTag: (T) -> String? = { null },
        id: (T) -> Long,
    ): Comparator<T> {
        val cache = HashMap<T, String>()
        return Comparator { a, b ->
            val ka = cache.getOrPut(a) { key(display(a), sortTag(a)) }
            val kb = cache.getOrPut(b) { key(display(b), sortTag(b)) }
            val byKey = ka.compareTo(kb)
            if (byKey != 0) byKey else id(a).compareTo(id(b))
        }
    }

    companion object {
        /** Prefix of every non-empty key; [EMPTY_KEY] sorts after all of them. */
        const val NON_EMPTY_PREFIX = '0'
        const val EMPTY_KEY = "1"

        /** §7 R7-13 / §19.8: `The `, `A `, `An `. */
        val ENGLISH_ARTICLES: List<String> = listOf("The", "A", "An")

        private val HEX = "0123456789abcdef".toCharArray()
        private val DIGIT_RUN = Regex("[0-9]+")

        /**
         * Leading articles for [locale]. The plan names only the English articles (§7, §19.8), so
         * every locale gets [ENGLISH_ARTICLES] until the owner rules on per-locale lists (BN-432);
         * callers can pass their own list to the constructor.
         */
        @Suppress("UNUSED_PARAMETER")
        fun articlesFor(locale: Locale): List<String> = ENGLISH_ARTICLES

        fun stripLeadingArticle(value: String, articles: List<String> = ENGLISH_ARTICLES): String {
            for (article in articles) {
                val n = article.length
                if (value.length > n + 1 &&
                    value.regionMatches(0, article, 0, n, ignoreCase = true) &&
                    value[n].isWhitespace()
                ) {
                    val rest = value.substring(n + 1).trimStart()
                    if (rest.isNotEmpty()) return rest
                }
            }
            return value
        }

        /** Rewrites digit runs so collation orders them numerically (see class KDoc). */
        internal fun numericPad(text: String): String = DIGIT_RUN.replace(text) { m ->
            val digits = m.value.trimStart('0').ifEmpty { "0" }
            val len = digits.length.coerceAtMost(99)
            (if (len < 10) "0$len" else "$len") + digits
        }
    }
}
