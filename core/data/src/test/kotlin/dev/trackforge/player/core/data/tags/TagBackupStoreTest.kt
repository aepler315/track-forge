package dev.trackforge.player.core.data.tags

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** §4 `tag_backups` as files, and the move of the v12 BLOBs (BN-400). */
@RunWith(RobolectricTestRunner::class)
class TagBackupStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var db: AppDatabase
    private val sql get() = db.openHelper.writableDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() = db.close()

    private fun store(dir: File = temp.root) = TagBackupStore(db) { dir }

    private suspend fun song(): Song {
        val id = db.songDao().upsert(
            Song(
                folderId = 0, normKey = "k", fileName = "S.flac", docUri = "d", title = "T", artist = null, albumArtist = null,
                album = null, rootId = 3, relPath = "A/S.flac", fileSize = 10, fileMtime = 20,
            ),
        )
        return db.songDao().getById(id)!!
    }

    private fun seedLegacy(vararg songIds: Long) {
        sql.execSQL("CREATE TABLE tag_backups_legacy (songId INTEGER NOT NULL, originalTagBlob BLOB NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(songId))")
        for (id in songIds) sql.execSQL("INSERT INTO tag_backups_legacy VALUES (?, ?, 55)", arrayOf<Any>(id, byteArrayOf(0, id.toByte())))
    }

    private fun legacyTableExists() =
        sql.query("SELECT 1 FROM sqlite_master WHERE name = 'tag_backups_legacy'").use { it.moveToFirst() }

    @Test
    fun `the first backup wins and records the file's identity`() = runBlocking<Unit> {
        val song = song()
        store().backUpOnce(song, byteArrayOf(1, 2))
        store().backUpOnce(song, byteArrayOf(9))
        assertThat(store().read(song.id)).isEqualTo(byteArrayOf(1, 2))
        val row = db.tagBackupDao().getForSong(song.id)!!
        assertThat(listOf(row.rootId, row.relPath, row.fileSize, row.fileMtime, row.sizeBytes))
            .containsExactly(3L, "A/S.flac", 10L, 20L, 2L).inOrder()
        assertThat(File(temp.root, "tag-backups").list()!!.toList()).containsExactly(row.blobPath.substringAfter('/'))
    }

    @Test
    fun `a damaged or missing file reads as no backup`() = runBlocking<Unit> {
        val song = song()
        store().backUpOnce(song, byteArrayOf(1, 2))
        val file = File(temp.root, db.tagBackupDao().getForSong(song.id)!!.blobPath)
        file.writeBytes(byteArrayOf(1, 3))
        assertThat(store().read(song.id)).isNull()
        file.delete()
        assertThat(store().read(song.id)).isNull()
    }

    @Test
    fun `v12 blobs move to files, including one whose song is gone`() = runBlocking<Unit> {
        val song = song()
        seedLegacy(song.id, 77)
        val store = store()
        // Readable before the move, so nothing depends on startup having finished.
        assertThat(store.has(song.id)).isTrue()
        assertThat(store.read(song.id)).isEqualTo(byteArrayOf(0, song.id.toByte()))

        store.relocateLegacy()

        assertThat(legacyTableExists()).isFalse()
        assertThat(store.read(song.id)).isEqualTo(byteArrayOf(0, song.id.toByte()))
        assertThat(store.read(77)).isEqualTo(byteArrayOf(0, 77))
        val moved = db.tagBackupDao().getForSong(song.id)!!
        assertThat(moved.createdAt).isEqualTo(55)
        assertThat(moved.relPath).isEqualTo("A/S.flac")
        assertThat(db.tagBackupDao().getForSong(77)!!.rootId).isNull()
    }

    @Test
    fun `a legacy backup is not replaced by the edited tags`() = runBlocking<Unit> {
        val song = song()
        seedLegacy(song.id)
        store().backUpOnce(song, byteArrayOf(9))
        assertThat(store().read(song.id)).isEqualTo(byteArrayOf(0, song.id.toByte()))
    }

    @Test
    fun `a failed move loses nothing and a later one finishes`() = runBlocking<Unit> {
        val song = song()
        seedLegacy(song.id)
        val blocked = store(temp.newFile("blocked"))
        assertThat(runCatching { blocked.relocateLegacy() }.isFailure).isTrue()
        assertThat(blocked.read(song.id)).isEqualTo(byteArrayOf(0, song.id.toByte()))

        store().relocateLegacy()
        assertThat(legacyTableExists()).isFalse()
        assertThat(store().read(song.id)).isEqualTo(byteArrayOf(0, song.id.toByte()))
    }
}
