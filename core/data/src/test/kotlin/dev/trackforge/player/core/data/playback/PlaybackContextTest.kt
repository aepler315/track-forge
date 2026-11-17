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
    fun `explicit list contexts keep excluded songs and search drops them`() {
        val songs = listOf(song(1, folderId = 1), song(2, folderId = 2))
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "ok"),
            Folder(id = 2, rootId = 1, relPath = "x", flags = FolderFlag.EXCL_SHUFFLE.bit),
        )
        val id = PlaybackContext.encodeList(listOf(2L, 1L, 2L))
        // R9-10: EXCL_SHUFFLE never applies to an explicitly opened playlist / list.
        assertThat(PlaybackContext.pool(PlaybackContext.PLAYLIST, id, songs, folders))
            .containsExactly(2L, 1L, 2L).inOrder()
        assertThat(PlaybackContext.pool(PlaybackContext.LIST, id, songs, folders))
            .containsExactly(2L, 1L, 2L).inOrder()
        // Search results are a broad pool and stay filtered.
        assertThat(PlaybackContext.pool(PlaybackContext.SEARCH, id, songs, folders))
            .containsExactly(1L)
    }

    @Test
    fun `explicitly opened excluded folder continues within itself and includes children`() {
        val songs = listOf(
            song(1, folderId = 2, trackNo = 1),
            song(2, folderId = 2, trackNo = 2),
            song(3, folderId = 3, trackNo = 1),
            song(4, folderId = 1, trackNo = 1),
        )
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "other"),
            Folder(
                id = 2,
                rootId = 1,
                relPath = "vault",
                flags = FolderFlag.EXCL_SHUFFLE.bit,
                flagsRecursive = FolderFlag.EXCL_SHUFFLE.bit,
            ),
            Folder(id = 3, rootId = 1, relPath = "vault/inner", parentId = 2),
        )
        assertThat(PlaybackContext.pool(PlaybackContext.FOLDER, "2", songs, folders))
            .containsExactly(1L, 2L, 3L).inOrder()
        // The same songs are dropped from the all-songs pool.
        assertThat(PlaybackContext.pool(PlaybackContext.ALL_SONGS, "", songs, folders))
            .containsExactly(4L)
    }

    @Test
    fun `album and artist contexts are never filtered`() {
        val songs = listOf(song(1, folderId = 2), song(2, folderId = 2))
        val folders = listOf(
            Folder(id = 2, rootId = 1, relPath = "x", flags = FolderFlag.EXCL_SHUFFLE.bit),
        )
        assertThat(PlaybackContext.pool(PlaybackContext.ARTIST, "Artist", songs, folders))
            .containsExactly(1L, 2L)
    }

    @Test
    fun `compact list id is bounded and stable`() {
        val ids = (1L..20_000L).toList()
        val compact = PlaybackContext.compactListId(ids)
        assertThat(compact.length).isLessThan(40)
        assertThat(PlaybackContext.isCompactListId(compact)).isTrue()
        assertThat(PlaybackContext.compactListId(ids)).isEqualTo(compact)
        assertThat(PlaybackContext.compactListId(ids.reversed())).isNotEqualTo(compact)
        assertThat(PlaybackContext.isCompactListId(PlaybackContext.encodeList(ids))).isFalse()
    }

    @Test
    fun `compact list ids resolve through the supplied list`() {
        val songs = listOf(song(1, folderId = 1), song(2, folderId = 1))
        val compact = PlaybackContext.compactListId(listOf(2L, 1L))
        assertThat(
            PlaybackContext.pool(PlaybackContext.LIST, compact, songs, emptyList(), listIds = listOf(2L, 1L)),
        ).containsExactly(2L, 1L).inOrder()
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
