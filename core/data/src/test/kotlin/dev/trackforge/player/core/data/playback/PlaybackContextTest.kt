package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.browse.AlbumKey
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

class PlaybackContextTest {

    @Test
    fun `empty setting is on`() {
        assertThat(PlaybackContext.isOn("")).isTrue()
        assertThat(PlaybackContext.isOn("true")).isTrue()
        assertThat(PlaybackContext.isOn("false")).isFalse()
    }

    @Test
    fun `playingFromLabel and libraryTab follow context type`() {
        val albumId = PlaybackContext.encodeAlbum(AlbumKey(4, "City of Evil"))
        assertThat(PlaybackContext.playingFromLabel(PlaybackContext.ALBUM, albumId))
            .isEqualTo("Playing from City of Evil")
        assertThat(PlaybackContext.libraryTab(PlaybackContext.ALBUM)).isEqualTo("albums")
        assertThat(PlaybackContext.playingFromLabel(PlaybackContext.ARTIST, "Avenged Sevenfold"))
            .isEqualTo("Playing from Avenged Sevenfold")
        assertThat(PlaybackContext.libraryTab(PlaybackContext.ARTIST)).isEqualTo("artists")
        assertThat(PlaybackContext.playingFromLabel(PlaybackContext.ALL_SONGS, ""))
            .isEqualTo("Playing from All songs")
        assertThat(PlaybackContext.libraryTab(PlaybackContext.ALL_SONGS)).isEqualTo("songs")
        assertThat(PlaybackContext.playingFromLabel(PlaybackContext.SEARCH, "1,2"))
            .isEqualTo("Playing from Search")
        assertThat(PlaybackContext.playingFromLabel(PlaybackContext.PLAYLIST, "1,2"))
            .isEqualTo("Playing from Playlist")
        assertThat(PlaybackContext.libraryTab(PlaybackContext.PLAYLIST)).isEqualTo("playlists")
        assertThat(PlaybackContext.playingFromLabel(PlaybackContext.LIST, "1,2"))
            .isEqualTo("Playing from Queue")
        assertThat(PlaybackContext.libraryTab(null)).isEqualTo("songs")
        assertThat(PlaybackContext.playingFromLabel(null, "", "City of Evil"))
            .isEqualTo("Playing from City of Evil")
    }

    @Test
    fun `nextId walks then stops`() {
        val ids = listOf(10L, 20L, 30L)
        assertThat(PlaybackContext.nextId(ids, 10L)).isEqualTo(20L)
        assertThat(PlaybackContext.nextId(ids, 30L)).isNull()
        assertThat(PlaybackContext.nextId(ids, 99L)).isEqualTo(10L)
        assertThat(PlaybackContext.nextId(emptyList(), 1L)).isNull()
    }

    @Test
    fun `album encode round-trips and pool follows track order`() {
        val key = AlbumKey(folderId = 4, title = "City of Evil")
        val encoded = PlaybackContext.encodeAlbum(key)
        assertThat(PlaybackContext.parseAlbum(encoded)).isEqualTo(key)
        val songs = listOf(
            song(2, folderId = 4, album = "City of Evil", trackNo = 2),
            song(1, folderId = 4, album = "City of Evil", trackNo = 1),
            song(9, folderId = 4, album = "Other", trackNo = 1),
        )
        val folders = listOf(Folder(id = 4, rootId = 1, relPath = "a"))
        assertThat(PlaybackContext.pool(PlaybackContext.ALBUM, encoded, songs, folders))
            .containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun `auto-continue pool skips EXCL_SHUFFLE folders`() {
        val songs = listOf(song(1, folderId = 1), song(2, folderId = 2), song(3, folderId = 1))
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "ok"),
            Folder(
                id = 2,
                rootId = 1,
                relPath = "skip",
                flags = FolderFlag.EXCL_SHUFFLE.bit,
                flagsRecursive = FolderFlag.EXCL_SHUFFLE.bit,
            ),
        )
        assertThat(PlaybackContext.pool(PlaybackContext.ALL_SONGS, "", songs, folders))
            .containsExactly(1L, 3L).inOrder()
    }

    @Test
    fun `list context preserves order and drops excluded`() {
        val songs = listOf(song(1, folderId = 1), song(2, folderId = 2))
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "ok"),
            Folder(id = 2, rootId = 1, relPath = "x", flags = FolderFlag.EXCL_SHUFFLE.bit),
        )
        val id = PlaybackContext.encodeList(listOf(2L, 1L, 2L))
        assertThat(PlaybackContext.pool(PlaybackContext.PLAYLIST, id, songs, folders))
            .containsExactly(1L)
    }

    private fun song(id: Long, folderId: Long, album: String? = "A", trackNo: Int = id.toInt()) = Song(
        id = id,
        folderId = folderId,
        normKey = "k/$id",
        fileName = "$id.flac",
        docUri = "content://$id",
        title = "T$id",
        artist = "Artist",
        albumArtist = null,
        album = album,
        trackNo = trackNo,
        durationMs = 1_000,
        addedAt = 0,
        fileMtime = 0,
        fileSize = 0,
    )
}
