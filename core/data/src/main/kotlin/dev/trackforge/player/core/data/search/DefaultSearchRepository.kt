package dev.trackforge.player.core.data.search

import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.SearchDao
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.hasFlag
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultSearchRepository @Inject constructor(
    private val searchDao: SearchDao,
    private val folderDao: FolderDao,
) : SearchRepository {

    override suspend fun searchSongs(query: String): List<Song> {
        val folded = fold(query)
        val tokens = folded.split(Regex("""\s+""")).map { it.filter(Char::isLetterOrDigit) }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        // OR-of-prefix-tokens: AND semantics would drop items matching only some query words,
        // but §7's golden test expects those to rank *below* strong matches, not vanish.
        val candidates = searchDao.searchSongCandidates(tokens.joinToString(" OR ") { "$it*" })
        val excludedFolderIds = excludedFolderIds(folderDao.getAll())

        return candidates
            .filterNot { it.folderId in excludedFolderIds }
            .map { song -> song to tier(song, folded) }
            .sortedWith(compareBy({ it.second }, { fold(it.first.title ?: it.first.fileName) }))
            .map { it.first }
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

    /**
     * §7: exclusion is evaluated at query time so flag changes never require a reindex. A folder
     * is excluded if it carries EXCL_SEARCH itself, or any ancestor carries it with the
     * recursive bit set.
     */
    private fun excludedFolderIds(folders: List<Folder>): Set<Long> {
        val byId = folders.associateBy { it.id }
        return folders.filter { folder ->
            if (folder.flags.hasFlag(FolderFlag.EXCL_SEARCH)) return@filter true
            var parent = folder.parentId?.let(byId::get)
            while (parent != null) {
                if (parent.flags.hasFlag(FolderFlag.EXCL_SEARCH) && parent.flagsRecursive.hasFlag(FolderFlag.EXCL_SEARCH)) {
                    return@filter true
                }
                parent = parent.parentId?.let(byId::get)
            }
            false
        }.map { it.id }.toSet()
    }
}
