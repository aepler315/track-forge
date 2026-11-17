package dev.trackforge.player.core.data.browse

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.DefaultLibraryRepository
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.SavedMix
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** §18.3 Delete file: SAF delete then drop the song (and attached variant/stems) from Room. */
@RunWith(RobolectricTestRunner::class)
class SongDeleteRoomIntegrationTest {

    private lateinit var db: AppDatabase
    private val deleted = mutableListOf<String>()
    private var deleteOk = true
    private lateinit var repository: DefaultLibraryRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = DefaultLibraryRepository(
            rootDao = db.rootDao(),
            folderDao = db.folderDao(),
            songDao = db.songDao(),
            variantDao = db.variantDao(),
            stemSetDao = db.stemSetDao(),
            stemDao = db.stemDao(),
            stemRegistryDao = db.stemRegistryDao(),
            savedMixDao = db.savedMixDao(),
            stemProfileDao = db.stemProfileDao(),
            fileTreeSource = object : FileTreeSource {
                override suspend fun listChildren(treeUri: String) = emptyList<FileTreeEntry>()
                override suspend fun delete(docUri: String): Boolean {
                    if (!deleteOk) return false
                    deleted += docUri
                    return true
                }
            },
            songTagValueDao = db.songTagValueDao(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `deleteSongFile removes the SAF document and library rows`() = runBlocking {
        val folderId = db.folderDao().upsert(Folder(rootId = 1, relPath = "A"))
        val songId = db.songDao().upsert(song(folderId, "Keep.flac"))
        db.variantDao().upsert(Variant(songId = songId, type = VariantType.INSTRUMENTAL, docUri = "inst"))
        val setId = db.stemSetDao().upsert(StemSet(songId = songId, dirDocUri = "stems", dirRelPath = "Keep"))
        db.stemDao().upsertAll(listOf(Stem(stemSetId = setId, rawName = "Bass", docUri = "stems/Bass.flac")))
        db.savedMixDao().upsert(SavedMix(songId = songId, mix = "{}"))
        db.songTagValueDao().replaceForSong(
            songId,
            listOf(dev.trackforge.player.core.model.SongTagValue(songId, dev.trackforge.player.core.model.TagValueField.ARTIST, 0, "Artist")),
        )

        assertThat(repository.deleteSongFile(songId)).isTrue()
        assertThat(deleted).containsExactly("doc://Keep.flac")
        assertThat(db.songDao().getById(songId)).isNull()
        assertThat(db.variantDao().getBySong(songId)).isEmpty()
        assertThat(db.stemSetDao().getBySong(songId)).isNull()
        assertThat(db.savedMixDao().get(songId)).isNull()
        assertThat(db.songTagValueDao().getForSong(songId)).isEmpty()
    }

    @Test
    fun `failed SAF delete leaves the song row`() = runBlocking {
        deleteOk = false
        val folderId = db.folderDao().upsert(Folder(rootId = 1, relPath = "A"))
        val songId = db.songDao().upsert(song(folderId, "Stay.flac"))
        assertThat(repository.deleteSongFile(songId)).isFalse()
        assertThat(deleted).isEmpty()
        assertThat(db.songDao().getById(songId)).isNotNull()
    }

    @Test
    fun `cue children are refused without touching storage`() = runBlocking {
        val folderId = db.folderDao().upsert(Folder(rootId = 1, relPath = "A"))
        val songId = db.songDao().upsert(song(folderId, "Cue.flac").copy(isCueChild = true))
        assertThat(repository.deleteSongFile(songId)).isFalse()
        assertThat(deleted).isEmpty()
        assertThat(db.songDao().getById(songId)).isNotNull()
    }

    private fun song(folderId: Long, fileName: String) = Song(
        folderId = folderId,
        normKey = fileName.lowercase(),
        fileName = fileName,
        docUri = "doc://$fileName",
        title = fileName.substringBeforeLast('.'),
        artist = "Artist",
        albumArtist = null,
        album = "Album",
    )
}
