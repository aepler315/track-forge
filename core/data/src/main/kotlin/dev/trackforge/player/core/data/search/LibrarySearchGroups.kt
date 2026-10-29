package dev.trackforge.player.core.data.search

import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.browse.AlbumRow
import dev.trackforge.player.core.data.browse.ArtistRow
import dev.trackforge.player.core.data.browse.LibraryBrowse
import dev.trackforge.player.core.data.excludedFolderIds
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import java.text.Normalizer
import java.util.Locale

data class LibrarySearchGroups(
    val artists: List<ArtistRow> = emptyList(),
    val albums: List<AlbumRow> = emptyList(),
)

/** Groups are built from eligible songs, never from unfiltered metadata or fuzzy song hits. */
object LibraryGroupSearch {
    fun eligibleSongs(songs: List<Song>, folders: List<Folder>, revealed: Boolean): List<Song> {
        val excluded = excludedFolderIds(folders, FolderFlag.EXCL_SEARCH)
        return PrivacyFilter.visibleSongs(songs, folders, revealed)
            .filterNot { it.folderId in excluded || it.missing || it.isCueSource }
    }

    fun search(query: String, songs: List<Song>, folders: List<Folder>): LibrarySearchGroups {
        val tokens = fold(query).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return LibrarySearchGroups()
        fun matches(value: String) = tokens.all { it in fold(value) }
        return LibrarySearchGroups(
            artists = LibraryBrowse.artists(songs, folders).filter { matches(it.name) },
            albums = LibraryBrowse.albums(songs, folders).filter { matches("${it.title} ${it.artist}") },
        )
    }

    private fun fold(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT).trim()
}