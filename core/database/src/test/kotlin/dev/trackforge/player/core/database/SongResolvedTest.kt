package dev.trackforge.player.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.TagMaskField
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** §5 [R5-41]/[R5-42]/[R5-43] `songs_resolved` (v13) picks raw tag vs path-derived value per field. */
@RunWith(RobolectricTestRunner::class)
class SongResolvedTest {

    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    @After
    fun tearDown() = db.close()

    private fun song(id: Long, mask: Set<TagMaskField>, title: String?, artist: String?) = Song(
        id = id, folderId = 1, normKey = "k$id", fileName = "f$id.flac", docUri = "doc$id",
        title = title, artist = artist, albumArtist = "Raw AA", album = "Raw Album",
        trackNo = 3, discNo = 1, year = 1999, genre = "Rock", composer = "C", comment = "c",
        pathTitle = "Path Title", pathArtist = "Path Artist", pathAlbum = "Path Album", pathTrackNo = 7,
        tagMaskEffective = TagMaskField.maskOf(mask),
    )

    @Test
    fun `bits follow declaration order (storage contract)`() {
        assertThat(TagMaskField.entries.map { it.bit })
            .containsExactly(1, 2, 4, 8, 16, 32, 64, 128, 256, 512).inOrder()
    }

    @Test
    fun `unmasked fields keep the raw tag, empty tags fall back to the path value`() = runBlocking {
        db.songDao().upsert(song(1, emptySet(), title = "Raw Title", artist = ""))
        val row = db.searchDao().getResolvedByIds(listOf(1)).single()
        assertThat(row.title).isEqualTo("Raw Title")
        assertThat(row.artist).isEqualTo("Path Artist") // R5-42: an enabled but empty tag derives
        assertThat(row.album).isEqualTo("Raw Album")
        assertThat(row.trackNo).isEqualTo(3)
        assertThat(row.genre).isEqualTo("Rock")
    }

    @Test
    fun `masked fields resolve to the path value or empty`() = runBlocking {
        val mask = setOf(
            TagMaskField.TITLE, TagMaskField.ALBUM_ARTIST, TagMaskField.ALBUM, TagMaskField.TRACK,
            TagMaskField.DISC, TagMaskField.YEAR, TagMaskField.GENRE, TagMaskField.COMPOSER, TagMaskField.COMMENT,
        )
        db.songDao().upsert(song(2, mask, title = "Raw Title", artist = "Raw Artist"))
        val row = db.searchDao().getResolvedByIds(listOf(2)).single()
        assertThat(row.title).isEqualTo("Path Title")
        assertThat(row.artist).isEqualTo("Raw Artist") // ARTIST not masked
        assertThat(row.albumArtist).isEqualTo("Path Artist") // R5-41: albumArtist derives like artist
        assertThat(row.album).isEqualTo("Path Album")
        assertThat(row.trackNo).isEqualTo(7)
        assertThat(listOf(row.discNo, row.year, row.genre, row.composer, row.comment)).containsExactly(null, null, null, null, null)
        // The raw tags are untouched in songs.
        assertThat(db.songDao().getById(2)!!.title).isEqualTo("Raw Title")
    }
}
