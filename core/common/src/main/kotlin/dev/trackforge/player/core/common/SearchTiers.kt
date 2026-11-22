package dev.trackforge.player.core.common

/**
 * One searchable item, as raw (tag-mask-resolved, [R7-06]) values. Multi-value fields carry one
 * entry per value [R7-07] (§5 list storage).
 */
data class SearchDoc(
    val title: String,
    val artists: List<String> = emptyList(),
    val albumArtists: List<String> = emptyList(),
    val album: String = "",
    val genres: List<String> = emptyList(),
    val composers: List<String> = emptyList(),
    val comment: String = "",
    val fileName: String = "",
    val relPath: String = "",
)

/**
 * §7 ranking tiers, a pure classifier for the match definitions of [R7-11]. Every comparison is
 * on [SearchText.fold] output [R7-03].
 *
 * | Tier | Match |
 * |---|---|
 * | 1 | folded title equals the folded query |
 * | 2 | folded title begins with the folded query (character prefix) |
 * | 3 | query tokens are a contiguous token run in the title; the last may prefix-match |
 * | 4 | an artist or album-artist value equals or begins with the query |
 * | 5 | album equals or begins with the query |
 * | 6 | whole-word run in an artist or album-artist value, or in the album |
 * | 7 | token run in a genre value, a composer value or the comment |
 * | 8 | token run in fileName + relPath |
 *
 * A mid-word substring (`Blackbird` for `black`) matches no tier, and there is no "matched some
 * tokens" tier: an item that fits none of 1–8 is not a result ([classify] returns null). Multi-value
 * fields are matched per value for tiers 4, 6 and 7 [R7-07], so a run never spans two artists.
 *
 * Tiers 7 and 8 use the same token-run rule as tier 3, last-token prefix included, so a result
 * does not vanish and reappear while the last word is being typed (BN-431).
 */
object SearchTiers {

    const val TITLE_EXACT = 1
    const val TITLE_PREFIX = 2
    const val TITLE_WORDS = 3
    const val ARTIST_EXACT_OR_PREFIX = 4
    const val ALBUM_EXACT_OR_PREFIX = 5
    const val ARTIST_ALBUM_WORDS = 6
    const val OTHER_TAGS = 7
    const val FILE_PATH = 8

    /** A query folded once, for classifying many items. */
    class Query internal constructor(
        val folded: String,
        val tokens: List<String>,
        val stripMarks: Boolean,
    ) {
        val isEmpty: Boolean get() = tokens.isEmpty() && folded.isEmpty()
    }

    /**
     * [diacriticFolding] false is the [R7-04] post-filter: query and fields are casefolded but
     * keep their marks, so `resume` no longer matches `Résumé`. A match in that form is always
     * a match in the mark-stripped form too, so the index needs no rebuild.
     */
    fun query(raw: String, diacriticFolding: Boolean = true): Query =
        Query(
            folded = SearchText.fold(raw, stripMarks = diacriticFolding),
            tokens = SearchText.tokens(raw, stripMarks = diacriticFolding),
            stripMarks = diacriticFolding,
        )

    /**
     * Best (lowest) tier of [doc] for [query], or null when it matches none.
     * [indexFileNames] false drops tier 8 (§19.7 Index filenames, [R7-18]).
     */
    fun classify(query: Query, doc: SearchDoc, indexFileNames: Boolean = true): Int? {
        if (query.isEmpty) return null
        titleTier(query, doc.title)?.let { return it }

        val people = doc.artists + doc.albumArtists
        if (people.any { exactOrPrefix(query, it) }) return ARTIST_EXACT_OR_PREFIX
        if (exactOrPrefix(query, doc.album)) return ALBUM_EXACT_OR_PREFIX
        if (people.any { tokenRun(query, it) } || tokenRun(query, doc.album)) return ARTIST_ALBUM_WORDS
        if (doc.genres.any { tokenRun(query, it) } ||
            doc.composers.any { tokenRun(query, it) } ||
            tokenRun(query, doc.comment)
        ) {
            return OTHER_TAGS
        }
        if (indexFileNames && (tokenRun(query, doc.fileName) || tokenRun(query, doc.relPath))) return FILE_PATH
        return null
    }

    /**
     * Tiers 1–3 against one name. Albums, artists, playlists and folders use this with their
     * display name as the "title" [R7-05], and so does settings search [R7-17].
     */
    fun titleTier(query: Query, title: String): Int? {
        if (query.isEmpty || title.isEmpty()) return null
        val folded = SearchText.fold(title, query.stripMarks)
        if (folded.isEmpty()) return null
        if (query.folded.isNotEmpty()) {
            if (folded == query.folded) return TITLE_EXACT
            if (folded.startsWith(query.folded)) return TITLE_PREFIX
        }
        return if (tokenRun(query.tokens, SearchText.tokens(title, query.stripMarks))) TITLE_WORDS else null
    }

    private fun exactOrPrefix(query: Query, value: String): Boolean {
        if (value.isEmpty() || query.folded.isEmpty()) return false
        return SearchText.fold(value, query.stripMarks).startsWith(query.folded)
    }

    private fun tokenRun(query: Query, value: String): Boolean {
        if (value.isEmpty()) return false
        return tokenRun(query.tokens, SearchText.tokens(value, query.stripMarks))
    }

    /**
     * True when [needle] occurs in [haystack] as a contiguous run of whole tokens, where the
     * last needle token may be a prefix of its haystack token (live typing: `paint it bl`).
     */
    fun tokenRun(needle: List<String>, haystack: List<String>): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return false
        val last = needle.lastIndex
        for (start in 0..haystack.size - needle.size) {
            var ok = true
            for (i in needle.indices) {
                val word = haystack[start + i]
                val hit = if (i == last) word.startsWith(needle[i]) else word == needle[i]
                if (!hit) {
                    ok = false
                    break
                }
            }
            if (ok) return true
        }
        return false
    }
}
