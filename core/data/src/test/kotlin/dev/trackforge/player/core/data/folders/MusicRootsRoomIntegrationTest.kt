package dev.trackforge.player.core.data.folders

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.DefaultLibraryRepository
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.SavedMix
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** §19.1 Music roots list-editor persist: enable/watch/reorder/remove through real Room. */
@RunWith(RobolectricTestRunner::class)
class MusicRootsRoomIntegrationTest {

    private lateinit var db: AppDatabase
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
            },
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `enable and watch persist on upsert`() = runBlocking {
        val id = repository.addRoot(Root(type = RootType.MAIN, treeUri = "main"))
        val stored = db.rootDao().getById(id)!!
        repository.addRoot(stored.copy(enabled = false, watch = false))

        val got = db.rootDao().getById(id)!!
        assertThat(got.enabled).isFalse()
        assertThat(got.watch).isFalse()
        assertThat(db.rootDao().getAllEnabled()).isEmpty()
    }

    @Test
    fun `reorder persists densified sortOrder`() = runBlocking {
        val a = repository.addRoot(Root(type = RootType.MAIN, treeUri = "a", sortOrder = 0))
        val b = repository.addRoot(Root(type = RootType.MAIN, treeUri = "b", sortOrder = 1))
        val c = repository.addRoot(Root(type = RootType.MAIN, treeUri = "c", sortOrder = 2))
        val current = db.rootDao().getAll()
        MusicRoots.move(current, from = 2, to = 0).forEach { repository.addRoot(it) }

        assertThat(db.rootDao().getAll().map { it.id }).containsExactly(c, a, b).inOrder()
        assertThat(db.rootDao().getAll().map { it.sortOrder }).containsExactly(0, 1, 2).inOrder()
    }

    @Test
    fun `deleteRoot drops songs variants stems folders and clears mappedMainRootId`() = runBlocking {
        val mainId = repository.addRoot(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        val instId = repository.addRoot(
            Root(type = RootType.INSTRUMENTAL, treeUri = "inst", sortOrder = 1, mappedMainRootId = mainId),
        )
        val otherId = repository.addRoot(Root(type = RootType.MAIN, treeUri = "other", sortOrder = 2))

        val mainFolder = db.folderDao().upsert(Folder(rootId = mainId, relPath = "Artist"))
        val otherFolder = db.folderDao().upsert(Folder(rootId = otherId, relPath = "Keep"))
        val songId = db.songDao().upsert(song(folderId = mainFolder, fileName = "Gone.flac"))
        db.songDao().upsert(song(folderId = otherFolder, fileName = "Keep.flac"))
        db.variantDao().upsert(Variant(songId = songId, type = VariantType.INSTRUMENTAL, docUri = "inst/Gone.flac"))
        val stemSetId = db.stemSetDao().upsert(StemSet(songId = songId, dirDocUri = "stems/Gone", dirRelPath = "Gone"))
        db.stemDao().upsertAll(
            listOf(Stem(stemSetId = stemSetId, rawName = "Bass", docUri = "stems/Gone/Bass.flac")),
        )
        db.savedMixDao().upsert(SavedMix(songId = songId, mix = "{}"))

        repository.deleteRoot(mainId)

        val roots = db.rootDao().getAll()
        assertThat(roots.map { it.id }).containsExactly(instId, otherId).inOrder()
        assertThat(roots.map { it.sortOrder }).containsExactly(0, 1).inOrder()
        assertThat(roots.single { it.id == instId }.mappedMainRootId).isNull()

        assertThat(db.folderDao().getAll().map { it.id }).containsExactly(otherFolder)
        assertThat(db.songDao().observeAll().first().map { it.fileName }).containsExactly("Keep.flac")
        assertThat(db.variantDao().getBySong(songId)).isEmpty()
        assertThat(db.stemSetDao().getBySong(songId)).isNull()
        assertThat(db.savedMixDao().get(songId)).isNull()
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

    @Test
    fun `adding a tree keys it, and re-adding the same tree re-enables the existing row`() = runBlocking<Unit> {
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        val id = repository.addRoot(MusicRoots.append(emptyList(), tree, RootType.MAIN))
        val stored = db.rootDao().getById(id)!!
        assertThat(stored.rootKey).isEqualTo("primary:Music")
        assertThat(stored.volumeUuid).isEqualTo("primary")
        repository.addRoot(stored.copy(enabled = false))

        // Re-pick the same directory (even choosing another type): no duplicate row, same id, enabled.
        val again = repository.addRoot(MusicRoots.append(db.rootDao().getAll(), tree, RootType.INSTRUMENTAL))
        assertThat(again).isEqualTo(id)
        val roots = db.rootDao().getAll()
        assertThat(roots).hasSize(1)
        assertThat(roots.single().enabled).isTrue()
        // Type is not changed by a re-pick; retyping is an explicit edit.
        assertThat(roots.single().type).isEqualTo(RootType.MAIN)
    }

    @Test
    fun `a root added without a key is keyed by the repository`() = runBlocking<Unit> {
        val id = repository.addRoot(
            Root(type = RootType.MAIN, treeUri = "content://com.example.cloud/tree/abc%2Fdef"),
        )
        assertThat(db.rootDao().getById(id)!!.rootKey).isEqualTo("com.example.cloud:abc/def")
    }
}
