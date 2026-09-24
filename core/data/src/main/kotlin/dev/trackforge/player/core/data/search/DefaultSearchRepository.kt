package dev.trackforge.player.core.data.search

import dev.trackforge.player.core.common.damerauLevenshtein
import dev.trackforge.player.core.data.excludedFolderIds
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.SearchDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultSearchRepository @Inject constructor(
    private val searchDao: SearchDao,
    private val songDao: SongDao,
    private val folderDao: FolderDao,
) : SearchRepository {

    override suspend fun searchSongs(query: String, privateRevealed: Boolean): List<Song> {
        val folded = fold(query)
        val tokens = folded.split(Regex("""\s+""")).map { it.filter(Char::isLetterOrDigit) }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        val folders = folderDao.getAll()
        val excludedFolderIds = excludedFolderIds(folders, FolderFlag.EXCL_SEARCH) +
            if (privateRevealed) emptySet() else excludedFolderIds(folders, FolderFlag.PRIVATE)

        // OR-of-prefix-tokens: AND semantics would drop items matching only some query words,
        // but §7's golden test expects those to rank *below* strong matches, not vanish.
        val candidates = searchDao.searchSongCandidates(tokens.joinToString(" OR ") { "$it*" })
            .filterNot { it.folderId in excludedFolderIds }

        val strict = candidates
            .map { song -> song to tier(song, folded) }
            .sortedWith(compareBy({ it.second }, { fold(it.first.title ?: it.first.fileName) }))
            .map { it.first }

        // The FTS prefix index can miss a query entirely when a typo lands early in a word (e.g.
        // a transposed first letter breaks every remaining prefix match), so a thin strict result
        // falls back to a full scan scored by edit distance instead of assuming there's nothing close.
        if (strict.size >= FUZZY_FALLBACK_THRESHOLD) return strict

        val strictIds = strict.mapTo(HashSet()) { it.id }
        val fuzzy = songDao.getAllActive()
            .filterNot { it.id in strictIds || it.folderId in excludedFolderIds }
            .mapNotNull { song -> fuzzyScore(song, tokens)?.let { score -> song to score } }
            .sortedWith(compareBy({ it.second }, { fold(it.first.title ?: it.first.fileName) }))
            .map { it.first }

        return strict + fuzzy
    }

    /**
     * §7 strict tiers. 1-8 per the spec table (relative to the full folded query); 9 = candidate
     * matched only some tokens (still shown, always last). Within-tier order is alphabetical;
     * the spec's play-count-desc primary sort awaits play-event capture.
     */
    private fun tier(song: Song, query: String): Int {
        val title = fold(song.title ?: "")
        val artist = fold(song.artist ?: "")
        val albumArtist = fold(song.albumArtist ?: "")
        val album = fold(song.album ?: "")

        return when {
            title == query -> 1
            title.startsWith(query) -> 2
            containsWholeWords(title, query) -> 3
            artist == query || artist.startsWith(query) || albumArtist == query || albumArtist.startsWith(query) -> 4
            album == query || album.startsWith(query) -> 5
            containsWholeWords(artist, query) || containsWholeWords(albumArtist, query) || containsWholeWords(album, query) -> 6
            containsWholeWords(fold(song.genre ?: ""), query) ||
                containsWholeWords(fold(song.composer ?: ""), query) ||
                containsWholeWords(fold(song.comment ?: ""), query) -> 7
            fold(song.fileName).contains(query) -> 8
            else -> 9
        }
    }

    /**
     * Tier 10 (fuzzy fallback, below every strict tier): a song qualifies only if *every* query
     * token is close to some whole word in one of its searchable fields — this fills in near-exact
     * matches the index missed, it does not relax the OR-partial semantics already covered by tier
     * 9. Tokens under 5 characters skip fuzzy matching and require an exact/prefix word match
     * instead, since an edit-distance-1 net over a 2-4 letter token catches almost everything.
     * Returns the summed best-per-token distance (for ranking within the tier), or null if any
     * token has no qualifying word.
     */
    private fun fuzzyScore(song: Song, tokens: List<String>): Int? {
        val words = searchableWords(song)
        var total = 0
        for (token in tokens) {
            val threshold = fuzzyThreshold(token.length)
            val best = words.minOfOrNull { word ->
                if (threshold == 0) {
                    if (word == token || word.startsWith(token)) 0 else Int.MAX_VALUE
                } else {
                    val distance = damerauLevenshtein(word, token)
                    if (distance <= threshold) distance else Int.MAX_VALUE
                }
            } ?: Int.MAX_VALUE
            if (best == Int.MAX_VALUE) return null
            total += best
        }
        return total
    }

    private fun fuzzyThreshold(termLength: Int): Int = when {
        termLength >= 9 -> 2
        termLength >= 5 -> 1
        else -> 0
    }

    private fun searchableWords(song: Song): List<String> {
        val fields = listOf(song.title, song.artist, song.albumArtist, song.album, song.fileName)
        return fields.filterNotNull()
            .flatMap { fold(it).split(Regex("""[^\p{L}\p{N}]+""")) }
            .filter { it.isNotEmpty() }
    }

    private fun containsWholeWords(haystack: String, needle: String): Boolean {
        if (needle.isEmpty() || haystack.isEmpty()) return false
        val pattern = Regex("""(?<![\p{L}\p{N}])${Regex.escape(needle)}(?![\p{L}\p{N}])""")
        return pattern.containsMatchIn(haystack)
    }

    /** Casefold + strip diacritics — mirrors the index tokenizer so ranking agrees with retrieval. */
    private fun fold(s: String): String {
        val decomposed = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        return decomposed.filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
    }

    private companion object {
        const val FUZZY_FALLBACK_THRESHOLD = 10
    }
}
