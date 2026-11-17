package dev.trackforge.player.core.data.search

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

class LibraryGroupSearchTest {
    private fun song(id: Long, folderId: Long = 1, artist: String = "Björk", album: String = "Début") = Song(
        id = id, folderId = folderId, normKey = "$id", fileName = "$id.flac", docUri = "content://$id",
        title = "Track $id", artist = artist, albumArtist = null, album = album,
    )

    @Test
    fun `group search folds accents and returns complete album counts`() {
        val songs = listOf(song(1), song(2))
        val groups = LibraryGroupSearch.search("bjork", songs, emptyList())
        assertThat(groups.artists.single().name).isEqualTo("Björk")
        assertThat(groups.artists.single().songCount).isEqualTo(2)
        assertThat(groups.albums.single().songCount).isEqualTo(2)
        assertThat(LibraryGroupSearch.search("debut bjork", songs, emptyList()).albums).hasSize(1)
        assertThat(LibraryGroupSearch.search("  ", songs, emptyList()).albums).isEmpty()
    }

    @Test
    fun `private and search excluded descendants never enter groups`() {
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "Public"),
            Folder(id = 2, rootId = 1, relPath = "Private", flags = FolderFlag.PRIVATE.bit, flagsRecursive = FolderFlag.PRIVATE.bit),
            Folder(id = 3, rootId = 1, parentId = 2, relPath = "Private/Child"),
            Folder(id = 4, rootId = 1, relPath = "Excluded", flags = FolderFlag.EXCL_SEARCH.bit, flagsRecursive = FolderFlag.EXCL_SEARCH.bit),
            Folder(id = 5, rootId = 1, parentId = 4, relPath = "Excluded/Child"),
        )
        val songs = listOf(song(1), song(2, 3, "Hidden"), song(3, 5, "Excluded"),
            song(4).copy(missing = true), song(5).copy(isCueSource = true))
        val eligible = LibraryGroupSearch.eligibleSongs(songs, folders, false)
        assertThat(eligible.map { it.id }).containsExactly(1L)
        assertThat(LibraryGroupSearch.search("hidden", eligible, folders).artists).isEmpty()
        assertThat(LibraryGroupSearch.eligibleSongs(songs, folders, true).map { it.id })
            .containsExactly(1L, 2L)
    }

    @Test
    fun `same titled albums in different folders retain separate identities`() {
        val groups = LibraryGroupSearch.search("debut", listOf(song(1), song(2, 2)), emptyList())
        assertThat(groups.albums.map { it.key.folderId }).containsExactly(1L, 2L)
    }
}