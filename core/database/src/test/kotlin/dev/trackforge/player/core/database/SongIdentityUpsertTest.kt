package dev.trackforge.player.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Pins the BN-044 hazard: Room `@Upsert` resolves conflicts by primary key only, so an id = 0
 * write that collides on UNIQUE(rootId, relPath, cueTrackNo) does not update the existing row.
 * Writers must look the row up by identity first. If Room's behaviour changes, update BN-044.
 */
@RunWith(RobolectricTestRunner::class)
class SongIdentityUpsertTest {

    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        AppDatabase::class.java,
    ).allowMainThreadQueries().build()

    @After
    fun tearDown() = db.close()

    private fun song(id: Long = 0, title: String) = Song(
        id = id, folderId = 1, normKey = "a/song", fileName = "song.flac", docUri = "content://doc/1",
        title = title, artist = null, albumArtist = null, album = null,
        rootId = 1, relPath = "A/song.flac", cueTrackNo = 0,
    )

    @Test
    fun `id-zero upsert colliding on file identity is silently dropped`() = runBlocking {
        val id = db.songDao().upsert(song(title = "Original"))
        assertThat(id).isGreaterThan(0L)

        val second = db.songDao().upsert(song(title = "Rescanned"))

        assertThat(second).isEqualTo(-1L)
        val rows = db.songDao().getAllActive()
        assertThat(rows).hasSize(1)
        assertThat(rows.single().title).isEqualTo("Original")
    }

    @Test
    fun `upsert with the identity row's id updates it`() = runBlocking {
        val id = db.songDao().upsert(song(title = "Original"))
        db.songDao().upsert(song(id = id, title = "Rescanned"))
        assertThat(db.songDao().getAllActive().single().title).isEqualTo("Rescanned")
    }
}
