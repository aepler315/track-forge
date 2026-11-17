package dev.trackforge.player.core.common

/**
 * Pure §7 tier classifier, exactly per [R7-11], with per-value matching of multi-value fields
 * per [R7-07]. BN-433, BN-434.
 *
 * All comparisons are on [SearchText.fold] output ([R7-03]); the query is folded once by the caller
 * through [Query]. Tiers (lower is better; each item takes its best tier):
 *
 * | Tier | Rule |
 * |---|---|
 * | 1 | folded title == folded query (`The Black!` for `the black`) |
 * | 2 | folded title starts with the folded query, character prefix (`The Blackening` for `the black`) |
 * | 3 | query tokens occur in the title as a contiguous token run; the last query token may be a prefix (`paint it bl`) |
 * | 4 | any artist or album-artist value: exact or character prefix |
 * | 5 | album: exact or character prefix |
 * | 6 | any artist / album-artist value, or the album: the tier-3 whole-word rule |
 * | 7 | any genre or composer value, or the comment: the tier-3 whole-word rule |
 * | 8 | fileName + relPath: the tier-3 whole-word rule |
 *
 * A mid-word substring matches nothing: `bird` and `lack` never match `Blackbird`, and `the black`
 * does not match it either. There is no tier 9 (the M1 repository's "some tokens matched" bucket
 * is not in the spec): an item no tier accepts gets `null`. Fuzzy fill ([TermDictionary], R7-14)
 * ranks below tier 8 and is the caller's job.
 *
 * Interpretations recorded in BN-433: the plan's own example "`Blackbird` for `black` matches no
 * exact tier" contradicts its tier-2 character-prefix rule for a one-word query (`blackbird` starts
 * with `black`), so the explicit rule wins and `black` puts `Blackbird` in tier 2; "token match"
 * for tiers 7 and 8 is the same contiguous whole-word matcher as tier 3.
 */
object SearchTiers {

    const val TIER_TITLE_EXACT = 1
    const val TIER_TITLE_PREFIX = 2
    const val TIER_TITLE_WORDS = 3
    const val TIER_ARTIST_EXACT_OR_PREFIX = 4
    const val TIER_ALBUM_EXACT_OR_PREFIX = 5
    const val TIER_ARTIST_ALBUM_WORDS = 6
    const val TIER_OTHER_TAGS = 7
    const val TIER_FILE_PATH = 8

    /** A folded query; build once per search. */
    class Query(raw: String) {
        val folded: String = SearchText.fold(raw)
        val tokens: List<String> = if (folded.isEmpty()) emptyList() else folded.split(' ')
        val isEmpty: Boolean get() = tokens.isEmpty()
    }

    /** Raw (unfolded) searchable fields of one canonical song (§7 R7-05 columns). */
    data class SongFields(
        val title: String? = null,
        val artists: List<String> = emptyList(),
        val albumArtists: List<String> = emptyList(),
        val album: String? = null,
        val genres: List<String> = emptyList(),
        val composers: List<String> = emptyList(),
        val comment: String? = null,
        val fileName: String? = null,
        val relPath: String? = null,
    )

    fun classify(query: String, song: SongFields, includeFileNames: Boolean = true): Int? =
        classify(Query(query), song, includeFileNames)

    /**
     * Best tier 1..8 for [song], or null. [includeFileNames] false drops tier 8 at query time
     * (§19.7 Index filenames off, R7-18).
     */
    fun classify(query: Query, song: SongFields, includeFileNames: Boolean = true): Int? {
        if (query.isEmpty) return null
        val title = SearchText.fold(song.title.orEmpty())
        if (title.isNotEmpty()) {
            if (title == query.folded) return TIER_TITLE_EXACT
            if (title.startsWith(query.folded)) return TIER_TITLE_PREFIX
            if (containsTokenRun(title, query)) return TIER_TITLE_WORDS
        }
        val artistValues = (song.artists + song.albumArtists).map(SearchText::fold).filter { it.isNotEmpty() }
        if (artistValues.any { it.startsWith(query.folded) }) return TIER_ARTIST_EXACT_OR_PREFIX
        val album = SearchText.fold(song.album.orEmpty())
        if (album.isNotEmpty() && album.startsWith(query.folded)) return TIER_ALBUM_EXACT_OR_PREFIX
        if (artistValues.any { containsTokenRun(it, query) } || containsTokenRun(album, query)) {
            return TIER_ARTIST_ALBUM_WORDS
        }
        val others = song.genres + song.composers + listOfNotNull(song.comment)
        if (others.any { containsTokenRun(SearchText.fold(it), query) }) return TIER_OTHER_TAGS
        if (includeFileNames) {
            val path = SearchText.fold(song.fileName.orEmpty() + " " + song.relPath.orEmpty())
            if (containsTokenRun(path, query)) return TIER_FILE_PATH
        }
        return null
    }

    /**
     * Tiers 1–3 with [name] as the "title": albums, artists, playlists and folders (§7 R7-05).
     * Null when none applies.
     */
    fun classifyName(query: Query, name: String?): Int? {
        if (query.isEmpty) return null
        val folded = SearchText.fold(name.orEmpty())
        if (folded.isEmpty()) return null
        return when {
            folded == query.folded -> TIER_TITLE_EXACT
            folded.startsWith(query.folded) -> TIER_TITLE_PREFIX
            containsTokenRun(folded, query) -> TIER_TITLE_WORDS
            else -> null
        }
    }

    fun classifyName(query: String, name: String?): Int? = classifyName(Query(query), name)

    /**
     * True when [query]'s tokens occur in [foldedText] as a contiguous whole-token run; the last
     * query token may match a token prefix (live typing). [foldedText] must already be folded.
     */
    fun containsTokenRun(foldedText: String, query: Query): Boolean {
        if (foldedText.isEmpty() || query.isEmpty) return false
        val words = foldedText.split(' ')
        val q = query.tokens
        if (q.size > words.size) return false
        val last = q.lastIndex
        outer@ for (start in 0..words.size - q.size) {
            for (i in 0 until last) {
                if (words[start + i] != q[i]) continue@outer
            }
            if (words[start + last].startsWith(q[last])) return true
        }
        return false
    }
}
