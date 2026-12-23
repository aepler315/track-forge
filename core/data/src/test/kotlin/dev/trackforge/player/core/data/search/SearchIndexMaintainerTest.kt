package dev.trackforge.player.core.data.search

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.scan.FakeFileTreeSource
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.FolderScanner
import dev.trackforge.player.core.data.scan.NullTagExtractor
import dev.trackforge.player.core.data.scan.fakeSettingsRepository
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.database.SearchIndexRow
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.TagMaskField
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** §7 [R7-02], §5 [R5-43]: the index holds folded, mask-resolved text and follows its songs. */
@RunWith(RobolectricTestRunner::class)
class SearchIndexMaintainerTest {

    private lateinit var db: AppDatabase
    private lateinit var index: SearchIndexMaintainer

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        index = SearchIndexMaintainer(db)
    }

    @After
    fun tearDown() = db.close()

    private fun song(n: Int, title: String? = "Song $n") = Song(
        folderId = 0, normKey = "k$n", fileName = "File$n.flac", docUri = "d$n", title = title, artist = null,
        albumArtist = null, album = null,
    )

    private suspend fun hits(query: String) = db.searchDao().searchSongIds(query).map { it.songId }

    @Test
    fun `rows hold folded, mask-resolved text`() = runBlocking<Unit> {
        val id = db.songDao().upsert(
            song(1, title = "Déjà Vu!").copy(
                artist = "Tagged", pathArtist = "Beyoncé", albumArtist = null, album = "AC/DC", genre = "Rock",
                relPath = "Beyoncé/Déjà.flac",
                tagMaskEffective = TagMaskField.ARTIST.bit or TagMaskField.GENRE.bit,
            ),
        )
        index.upsert(listOf(id))
        assertThat(db.searchIndexDao().get(id)).isEqualTo(
            SearchIndexRow(
                id, title = "deja vu", artist = "beyonce", albumArtist = "beyonce", album = "ac dc", genre = "",
                composer = "", comment = "", fileName = "file1 flac", relPath = "beyonce deja flac",
            ),
        )
        assertThat(hits("tagged*")).isEmpty()
        assertThat(hits("beyonce*")).containsExactly(id)
    }

    @Test
    fun `upsert replaces and delete removes`() = runBlocking<Unit> {
        val id = db.songDao().upsert(song(1, title = "Before"))
        index.upsert(listOf(id))
        db.songDao().upsert(db.songDao().getById(id)!!.copy(title = "After"))
        index.upsert(listOf(id, id))
        assertThat(hits("before*")).isEmpty()
        assertThat(hits("after*")).containsExactly(id)

        index.delete(listOf(id))
        assertThat(db.searchIndexDao().count()).isEqualTo(0)
        // An id whose song is gone loses its row too.
        index.upsert(listOf(id))
        db.songDao().deleteByIds(listOf(id))
        index.upsert(listOf(id))
        assertThat(db.searchIndexDao().count()).isEqualTo(0)
    }

    @Test
    fun `ensureBuilt builds once per version and resumes an interrupted build`() = runBlocking<Unit> {
        val count = SearchIndexMaintainer.PAGE + 7 // more than one page
        db.runInTransaction { runBlocking { repeat(count) { db.songDao().upsert(song(it)) } } }
        db.searchIndexDao().insertAll(listOf(SearchIndexRow(999_999, "stale", "", "", "", "", "", "", "", "")))
        index.ensureBuilt()
        assertThat(db.searchIndexDao().count()).isEqualTo(count)

        // A later process trusts the watermark.
        db.searchIndexDao().clear()
        SearchIndexMaintainer(db).ensureBuilt()
        assertThat(db.searchIndexDao().count()).isEqualTo(0)

        // An interrupted rebuild leaves the watermark blank.
        db.settingsDao().upsert(dev.trackforge.player.core.model.SettingEntry(SearchIndexMaintainer.VERSION_KEY, ""))
        SearchIndexMaintainer(db).ensureBuilt()
        assertThat(db.searchIndexDao().count()).isEqualTo(count)
    }

    @Test
    fun `a scan indexes what it writes, folder path included`() = runBlocking<Unit> {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main"))
        val tree = mapOf(
            "main" to listOf(FileTreeEntry("Zebra", "main/Zebra", isDirectory = true, mtime = 0, size = 0)),
            "main/Zebra" to listOf(FileTreeEntry("Tune.flac", "main/Zebra/Tune.flac", isDirectory = false, mtime = 1, size = 1)),
        )
        FolderScanner(
            fileTreeSource = FakeFileTreeSource(tree), tagExtractor = NullTagExtractor(), rootDao = db.rootDao(),
            folderDao = db.folderDao(), songDao = db.songDao(), variantDao = db.variantDao(), stemSetDao = db.stemSetDao(),
            stemDao = db.stemDao(), stemRegistryDao = db.stemRegistryDao(), settingsRepository = fakeSettingsRepository(),
            libraryHealthDao = db.libraryHealthDao(), searchIndex = index,
        ).scanAll()
        assertThat(hits("tune*")).hasSize(1)
        assertThat(hits("zebra*")).hasSize(1)
    }
}
