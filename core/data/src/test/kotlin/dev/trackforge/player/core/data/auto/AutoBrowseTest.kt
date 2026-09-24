package dev.trackforge.player.core.data.auto

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Playlist
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

class AutoBrowseTest {

    @Test
    fun `PRIVATE and HIDE_REMOTE songs never appear even under artists`() {
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "Visible"),
            Folder(id = 2, rootId = 1, relPath = "Hidden", flags = FolderFlag.HIDE_REMOTE.bit),
            Folder(id = 3, rootId = 1, relPath = "Private", flags = FolderFlag.PRIVATE.bit),
        )
        val songs = listOf(
            song(1, 1, "Open", "A"),
            song(2, 2, "Remote", "A"),
            song(3, 3, "Secret", "A"),
        )
        val snap = AutoSnapshot(songs = songs, folders = folders)
        val visible = AutoBrowse.visibleSongs(songs, folders)
        assertThat(visible.map { it.id }).containsExactly(1L)
        val artists = AutoBrowse.children(AutoBrowse.tabId("artists"), snap, AndroidAutoTabsDefault)
        assertThat(artists.map { it.title }).containsExactly("A")
        val artistChildren = AutoBrowse.children(artists.single().mediaId, snap, AndroidAutoTabsDefault)
        assertThat(artistChildren.map { it.title }).containsExactly("Open")
    }

    @Test
    fun `recursive HIDE_REMOTE on a parent hides descendants`() {
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "Parent", flags = FolderFlag.HIDE_REMOTE.bit, flagsRecursive = FolderFlag.HIDE_REMOTE.bit),
            Folder(id = 2, rootId = 1, relPath = "Parent/Child", parentId = 1),
        )
        val songs = listOf(song(10, 2, "Buried", "B"))
        assertThat(AutoBrowse.visibleSongs(songs, folders)).isEmpty()
    }

    @Test
    fun `root children follow the Auto tab setting`() {
        val snap = AutoSnapshot()
        val tabs = listOf("songs", "folders")
        assertThat(AutoBrowse.children(AutoBrowse.ROOT, snap, tabs).map { it.mediaId })
            .containsExactly(AutoBrowse.tabId("songs"), AutoBrowse.tabId("folders"))
            .inOrder()
    }

    @Test
    fun `album play ids are the tracks not hidden songs`() {
        val folders = listOf(Folder(id = 1, rootId = 1, relPath = "AlbumFolder"))
        val songs = listOf(
            song(1, 1, "One", "Art", album = "Black"),
            song(2, 1, "Two", "Art", album = "Black"),
        )
        val snap = AutoSnapshot(songs = songs, folders = folders)
        val albums = AutoBrowse.children(AutoBrowse.tabId("albums"), snap, AndroidAutoTabsDefault)
        assertThat(albums).hasSize(1)
        assertThat(AutoBrowse.playIds(albums.single().mediaId, snap)).containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun `STEMS roots are omitted from the folders tab`() {
        val roots = listOf(
            Root(id = 1, type = RootType.MAIN, treeUri = "main"),
            Root(id = 2, type = RootType.STEMS, treeUri = "stems"),
        )
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "Music"),
            Folder(id = 2, rootId = 2, relPath = "Drums"),
        )
        val kids = AutoBrowse.children(
            AutoBrowse.tabId("folders"),
            AutoSnapshot(folders = folders, roots = roots),
            listOf("folders"),
        )
        assertThat(kids.map { it.title }).containsExactly("Music")
    }

    @Test
    fun `playlist play ids skip missing and hidden songs`() {
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "Ok"),
            Folder(id = 2, rootId = 1, relPath = "Hid", flags = FolderFlag.PRIVATE.bit),
        )
        val visible = song(1, 1, "Keep", "A")
        val hidden = song(2, 2, "Drop", "A")
        val snap = AutoSnapshot(
            songs = listOf(visible, hidden),
            folders = folders,
            playlists = listOf(Playlist(id = 9, name = "Mix")),
            playlistSongs = mapOf(9L to listOf(visible, hidden)),
        )
        assertThat(AutoBrowse.playIds("${AutoBrowse.PLAYLIST_PREFIX}9", snap)).containsExactly(1L)
    }

    private fun song(
        id: Long,
        folderId: Long,
        title: String,
        artist: String,
        album: String? = null,
    ) = Song(
        id = id,
        folderId = folderId,
        normKey = title.lowercase(),
        fileName = "$title.flac",
        docUri = "doc://$title",
        title = title,
        artist = artist,
        albumArtist = artist,
        album = album,
    )

    private val AndroidAutoTabsDefault = listOf("artists", "albums", "playlists", "songs")
}
