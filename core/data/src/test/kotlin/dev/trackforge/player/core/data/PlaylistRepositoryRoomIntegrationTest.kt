package dev.trackforge.player.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlaylistRepositoryRoomIntegrationTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: DefaultPlaylistRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = DefaultPlaylistRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `picker batch appends once in order and rejects deleted playlists`() = runBlocking {
        val id = repository.createPlaylist("Selected songs")
        val a = insertSong("a", "A.flac")
        val b = insertSong("b", "B.flac")
        val songs = db.songDao().getAllActive().associateBy { it.id }
        repository.addSongs(id, listOf(songs.getValue(a), songs.getValue(b), songs.getValue(a)))
        val items = repository.observeItems(id).first()
        assertThat(items.map { it.item.songId }).containsExactly(a, b).inOrder()
        assertThat(items.map { it.item.position }).containsExactly(0, 1).inOrder()
        repository.deletePlaylist(id)
        val result = runCatching { repository.addSongs(id, listOf(songs.getValue(a))) }
        assertThat(result.isFailure).isTrue()
        assertThat(repository.observeItems(id).first()).isEmpty()
    }

    @Test
    fun `failed picker batch rolls back all inserted songs`() = runBlocking {
        val id = repository.createPlaylist("Atomic add")
        val a = insertSong("a", "A.flac")
        val b = insertSong("b", "B.flac")
        val songs = db.songDao().getAllActive().associateBy { it.id }
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_second BEFORE INSERT ON playlist_items WHEN NEW.position = 1 " +
                "BEGIN SELECT RAISE(ABORT, 'injected failure'); END",
        )
        val result = runCatching { repository.addSongs(id, listOf(songs.getValue(a), songs.getValue(b))) }
        assertThat(result.isFailure).isTrue()
        assertThat(repository.observeItems(id).first()).isEmpty()
    }

    private suspend fun insertSong(normKey: String, fileName: String): Long =
        db.songDao().upsert(
            Song(
                folderId = 0,
                normKey = normKey,
                fileName = fileName,
                docUri = "doc://$fileName",
                title = fileName.substringBeforeLast('.'),
                artist = "Some Artist",
                albumArtist = null,
                album = null,
                durationMs = 200_000,
            ),
        )

    @Test
    fun `failed reorder retains original playlist`() = runBlocking {
        val id = repository.createPlaylist("Rollback")
        repository.addSong(id, null, "A.flac")
        repository.addSong(id, null, "B.flac")
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_playlist BEFORE INSERT ON playlist_items " +
                "BEGIN SELECT RAISE(ABORT, 'injected failure'); END",
        )
        try { repository.move(id, 0, 1) } catch (_: Exception) { }
        assertThat(repository.observeItems(id).first().map { it.item.relPath })
            .containsExactly("A.flac", "B.flac").inOrder()
    }

    @Test
    fun `create, rename, add songs, reorder, and remove`() = runBlocking {
        val songA = insertSong("a", "A.flac")
        val songB = insertSong("b", "B.flac")
        val songC = insertSong("c", "C.flac")

        val playlistId = repository.createPlaylist("Road Trip")
        repository.addSong(playlistId, songA, "A.flac")
        repository.addSong(playlistId, songB, "B.flac")
        repository.addSong(playlistId, songC, "C.flac")

        repository.renamePlaylist(playlistId, "Long Road Trip")
        assertThat(repository.observePlaylists().first().single().name).isEqualTo("Long Road Trip")

        repository.move(playlistId, fromPosition = 2, toPosition = 0) // [C, A, B]
        val afterMove = repository.observeItems(playlistId).first()
        assertThat(afterMove.map { it.item.songId }).containsExactly(songC, songA, songB).inOrder()
        assertThat(afterMove.map { it.item.position }).containsExactly(0, 1, 2).inOrder()

        val itemToRemove = afterMove.first { it.item.songId == songA }.item.id
        repository.removeItem(playlistId, itemToRemove)
        val afterRemove = repository.observeItems(playlistId).first()
        assertThat(afterRemove.map { it.item.songId }).containsExactly(songC, songB).inOrder()
        assertThat(afterRemove.map { it.item.position }).containsExactly(0, 1).inOrder()
    }

    @Test
    fun `blank playlist names fall back to Playlist`() = runBlocking {
        val id = repository.createPlaylist("   ")
        assertThat(repository.observePlaylists().first().single().name).isEqualTo("Playlist")
        repository.renamePlaylist(id, "")
        assertThat(repository.observePlaylists().first().single().name).isEqualTo("Playlist")
    }

    @Test
    fun `deleting a playlist deletes its items too`() = runBlocking {
        val songId = insertSong("solo", "Solo.flac")
        val playlistId = repository.createPlaylist("Temp")
        repository.addSong(playlistId, songId, "Solo.flac")

        repository.deletePlaylist(playlistId)

        assertThat(repository.observePlaylists().first()).isEmpty()
        assertThat(db.playlistItemDao().getByPlaylist(playlistId)).isEmpty()
    }

    @Test
    fun `importM3u8 matches known songs and keeps unresolved entries with null song`() = runBlocking {
        val knownSongId = insertSong("artist/known song", "Known Song.flac")
        val content = """
            #EXTM3U
            #EXTINF:200,Some Artist - Known Song
            Artist/Known Song.flac
            #EXTINF:180,Missing Artist - Missing Song
            Artist/Missing Song.flac
        """.trimIndent()

        val playlistId = repository.importM3u8("Imported", content)

        val entries = repository.observeItems(playlistId).first()
        assertThat(entries).hasSize(2)
        assertThat(entries[0].item.songId).isEqualTo(knownSongId)
        assertThat(entries[0].song?.fileName).isEqualTo("Known Song.flac")
        assertThat(entries[1].item.songId).isNull()
        assertThat(entries[1].song).isNull()
        assertThat(entries[1].item.relPath).isEqualTo("Artist/Missing Song.flac")
    }

    @Test
    fun `exportM3u8 round-trips through importM3u8`() = runBlocking {
        val songId = insertSong("artist/round trip", "Round Trip.flac")
        val originalPlaylistId = repository.createPlaylist("Original")
        repository.addSong(originalPlaylistId, songId, "Artist/Round Trip.flac")

        val exported = repository.exportM3u8(originalPlaylistId)
        val reimportedPlaylistId = repository.importM3u8("Reimported", exported)

        val original = repository.observeItems(originalPlaylistId).first()
        val reimported = repository.observeItems(reimportedPlaylistId).first()
        assertThat(reimported.map { it.item.songId }).containsExactlyElementsIn(original.map { it.item.songId })
        assertThat(reimported.single().item.relPath).isEqualTo("Artist/Round Trip.flac")
    }

    /** §4 [R4-01]: every way of adding a song stores its identity, not the name the caller passed. */
    @Test
    fun `items store the song's root, path and cue track`() = runBlocking<Unit> {
        val id = repository.createPlaylist("Identity")
        val songId = db.songDao().upsert(
            Song(
                folderId = 0, normKey = "a/album", fileName = "Album.flac", docUri = "doc://1", title = "T", artist = null,
                albumArtist = null, album = null, rootId = 4, relPath = "A/Album.flac", cueTrackNo = 3,
            ),
        )
        repository.addSong(id, songId, "Album.flac")
        repository.addSongs(id, listOf(db.songDao().getById(songId)!!))
        repository.addSong(id, null, "Missing.flac")
        val imported = repository.importM3u8("Imported", "a/ALBUM.flac")

        val items = db.playlistItemDao().getByPlaylist(id) + db.playlistItemDao().getByPlaylist(imported)
        assertThat(items.map { listOf(it.songId, it.rootId, it.relPath, it.cueTrackNo) }).containsExactly(
            listOf(songId, 4L, "A/Album.flac", 3),
            listOf(songId, 4L, "A/Album.flac", 3),
            listOf(null, null, "Missing.flac", 0),
            listOf(songId, 4L, "A/Album.flac", 3),
        ).inOrder()
    }
}
