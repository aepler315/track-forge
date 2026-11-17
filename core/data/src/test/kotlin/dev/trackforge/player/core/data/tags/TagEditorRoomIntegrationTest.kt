package dev.trackforge.player.core.data.tags

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.TagCandidate
import dev.trackforge.player.core.common.TagFields
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.DefaultSettingsRepository
import dev.trackforge.player.core.model.SettingEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TagEditorRoomIntegrationTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `first save writes backup blob, later save keeps it, restore round-trips`() = runBlocking {
        val songId = db.songDao().upsert(sample(title = "Original", artist = "A"))
        val settings = DefaultSettingsRepository(db.settingsDao())
        val lookup = RecordingLookup()
        val editor = DefaultTagEditorRepository(db.songDao(), db.tagBackupDao(), settings, lookup)

        editor.save(songId, TagFields(title = "Edited", artist = "B", album = "X"))
        val afterFirst = db.songDao().getById(songId)!!
        assertThat(afterFirst.title).isEqualTo("Edited")
        assertThat(editor.hasBackup(songId)).isTrue()

        editor.save(songId, TagFields(title = "Again", artist = "C"))
        val blob = db.tagBackupDao().get(songId)!!.originalTagBlob
        assertThat(TagFields.decode(blob).title).isEqualTo("Original")
        assertThat(db.songDao().getById(songId)!!.title).isEqualTo("Again")

        assertThat(editor.restore(songId)).isTrue()
        val restored = db.songDao().getById(songId)!!
        assertThat(restored.title).isEqualTo("Original")
        assertThat(restored.artist).isEqualTo("A")
        Unit
    }

    @Test
    fun `save and restore keep song_tag_values in step with the scalar columns`() = runBlocking {
        val songId = db.songDao().upsert(sample(title = "Original", artist = "A"))
        val editor = DefaultTagEditorRepository(
            db.songDao(),
            db.tagBackupDao(),
            DefaultSettingsRepository(db.settingsDao()),
            RecordingLookup(),
            db.songTagValueDao(),
        )

        editor.save(songId, TagFields(title = "Edited", artist = "B", genre = "Metal"))
        suspend fun values() = db.songTagValueDao().getForSong(songId).associate { it.field.name to it.value }
        assertThat(values()).containsExactly("ARTIST", "B", "GENRE", "Metal")

        assertThat(editor.restore(songId)).isTrue()
        assertThat(values()).containsExactly("ARTIST", "A", "ALBUM_ARTIST", "A")
        Unit
    }

    @Test
    fun `backup is unconditional even with a stale stored toggle value`() = runBlocking {
        // §19.10 [R19.10-06]: meta.backupTagsBeforeWrite is a removed key; an M1 "false" is ignored.
        db.settingsDao().upsert(SettingEntry("meta.backupTagsBeforeWrite", "false"))
        val songId = db.songDao().upsert(sample(title = "Original"))
        val settings = DefaultSettingsRepository(db.settingsDao())
        val editor = DefaultTagEditorRepository(db.songDao(), db.tagBackupDao(), settings, RecordingLookup())

        editor.save(songId, TagFields(title = "Edited"))
        assertThat(editor.hasBackup(songId)).isTrue()
        assertThat(editor.restore(songId)).isTrue()
        assertThat(db.songDao().getById(songId)!!.title).isEqualTo("Original")
        Unit
    }

    @Test
    fun `fetch returns lookup candidates`() = runBlocking {
        val lookup = RecordingLookup(
            listOf(TagCandidate(title = "The Black", artist = "Asking Alexandria", source = "musicbrainz")),
        )
        val editor = DefaultTagEditorRepository(
            db.songDao(),
            db.tagBackupDao(),
            DefaultSettingsRepository(db.settingsDao()),
            lookup,
        )
        val got = editor.fetch(TagFields(title = "The Black"))
        assertThat(got).hasSize(1)
        assertThat(got.single().title).isEqualTo("The Black")
        Unit
    }

    private fun sample(title: String, artist: String? = null) = Song(
        folderId = 0,
        normKey = "n",
        fileName = "S.flac",
        docUri = "doc://S.flac",
        title = title,
        artist = artist,
        albumArtist = artist,
        album = null,
    )

    private class RecordingLookup(
        private val results: List<TagCandidate> = emptyList(),
    ) : MetadataLookup {
        override suspend fun search(query: TagFields): List<TagCandidate> = results
    }
}
