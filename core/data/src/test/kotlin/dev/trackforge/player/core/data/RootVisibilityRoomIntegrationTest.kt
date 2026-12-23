package dev.trackforge.player.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.data.search.DefaultSearchRepository
import dev.trackforge.player.core.data.search.SearchIndexMaintainer
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantType
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Gap `disabled-root-visibility` (§4 roots.enabled, §19.1 per-root enable): songs of a disabled
 * MAIN root vanish from browse, search and fuzzy fallback, and variants/stems of a disabled
 * INSTRUMENTAL/STEMS root are not offered for playback. Re-enabling restores everything — the
 * filter is query-time, nothing is deleted.
 */
@RunWith(RobolectricTestRunner::class)
class RootVisibilityRoomIntegrationTest {

    private lateinit var db: AppDatabase
    private lateinit var library: DefaultLibraryRepository
    private lateinit var search: DefaultSearchRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        library = DefaultLibraryRepository(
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
        search = DefaultSearchRepository(db.searchDao(), db.songDao(), db.folderDao(), SearchIndexMaintainer(db))
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun song(rootId: Long, folderId: Long, title: String, isCueSource: Boolean = false): Long =
        db.songDao().upsert(
            Song(
                folderId = folderId,
                normKey = title.lowercase(),
                fileName = "$title.flac",
                docUri = "doc://$rootId/$title.flac",
                title = title,
                artist = "Artist",
                albumArtist = null,
                album = null,
                isCueSource = isCueSource,
                rootId = rootId,
                relPath = "$title.flac",
            ),
        )

    private suspend fun setEnabled(rootId: Long, enabled: Boolean) {
        val root = db.rootDao().getById(rootId)!!
        db.rootDao().upsert(root.copy(enabled = enabled))
    }

    @Test
    fun `songs of a disabled main root are hidden from browse, folders and search`() = runBlocking<Unit> {
        val keepRoot = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "keep"))
        val hideRoot = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "hide"))
        val keepFolder = db.folderDao().upsert(Folder(rootId = keepRoot, relPath = ""))
        val hideFolder = db.folderDao().upsert(Folder(rootId = hideRoot, relPath = ""))
        song(keepRoot, keepFolder, "Midnight Keep")
        song(hideRoot, hideFolder, "Midnight Hidden")

        setEnabled(hideRoot, false)

        assertThat(library.observeAllSongs().first().map { it.title }).containsExactly("Midnight Keep")
        assertThat(library.observeSongsInFolder(hideFolder).first()).isEmpty()
        assertThat(search.searchSongs("midnight").map { it.title }).containsExactly("Midnight Keep")
        // Fuzzy fallback path (typo the FTS prefix index misses) reads getAllActive.
        assertThat(db.songDao().getAllActive().map { it.title }).containsExactly("Midnight Keep")

        setEnabled(hideRoot, true)
        assertThat(library.observeAllSongs().first().map { it.title })
            .containsExactly("Midnight Keep", "Midnight Hidden")
        assertThat(search.searchSongs("midnight").map { it.title })
            .containsExactly("Midnight Keep", "Midnight Hidden")
    }

    @Test
    fun `toggling a root re-emits the browse flow`() = runBlocking<Unit> {
        val rootId = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main"))
        val folderId = db.folderDao().upsert(Folder(rootId = rootId, relPath = ""))
        song(rootId, folderId, "Only")
        assertThat(library.observeAllSongs().first()).hasSize(1)

        val next = library.observeAllSongs().drop(1)
        val emitted = async { withTimeout(5_000) { next.first() } }
        yield()
        setEnabled(rootId, false)
        assertThat(emitted.await()).isEmpty()
    }

    @Test
    fun `songs without a resolved root stay visible`() = runBlocking<Unit> {
        val folderId = db.folderDao().upsert(Folder(rootId = 99, relPath = ""))
        db.songDao().upsert(
            Song(
                folderId = folderId, normKey = "legacy", fileName = "Legacy.flac", docUri = "doc://legacy",
                title = "Legacy", artist = null, albumArtist = null, album = null,
            ),
        )
        assertThat(library.observeAllSongs().first().map { it.title }).containsExactly("Legacy")
    }

    @Test
    fun `songs with unresolved identity follow their folder's root`() = runBlocking<Unit> {
        // e.g. a v10 backfill collision loser: rootId NULL, but its folder belongs to the root.
        val rootId = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main"))
        val folderId = db.folderDao().upsert(Folder(rootId = rootId, relPath = ""))
        db.songDao().upsert(
            Song(
                folderId = folderId, normKey = "loser", fileName = "Loser.flac", docUri = "doc://loser",
                title = "Loser", artist = null, albumArtist = null, album = null,
            ),
        )
        assertThat(library.observeAllSongs().first().map { it.title }).containsExactly("Loser")

        setEnabled(rootId, false)
        assertThat(library.observeAllSongs().first()).isEmpty()
        assertThat(db.songDao().getAllActive()).isEmpty()
        assertThat(search.searchSongs("loser")).isEmpty()
    }

    @Test
    fun `instrumental and stems of disabled variant roots are not offered`() = runBlocking<Unit> {
        val mainRoot = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main"))
        val instRoot = db.rootDao().upsert(Root(type = RootType.INSTRUMENTAL, treeUri = "inst"))
        val stemsRoot = db.rootDao().upsert(Root(type = RootType.STEMS, treeUri = "stems"))
        val folderId = db.folderDao().upsert(Folder(rootId = mainRoot, relPath = ""))
        val songId = song(mainRoot, folderId, "Song")
        db.variantDao().upsert(
            Variant(songId = songId, type = VariantType.INSTRUMENTAL, docUri = "inst/Song.flac", rootId = instRoot),
        )
        val setId = db.stemSetDao().upsert(
            StemSet(songId = songId, dirDocUri = "stems/Song", dirRelPath = "Song", rootId = stemsRoot),
        )
        db.stemDao().upsertAll(listOf(Stem(stemSetId = setId, rawName = "Bass", docUri = "stems/Song/Bass.flac")))

        assertThat(library.instrumentalUri(songId)).isEqualTo("inst/Song.flac")
        assertThat(library.stemsForSong(songId)).hasSize(1)

        setEnabled(instRoot, false)
        setEnabled(stemsRoot, false)
        assertThat(library.instrumentalUri(songId)).isNull()
        assertThat(library.stemsForSong(songId)).isEmpty()
        // Rows are kept: re-enabling restores them without a rescan.
        setEnabled(instRoot, true)
        setEnabled(stemsRoot, true)
        assertThat(library.instrumentalUri(songId)).isEqualTo("inst/Song.flac")
        assertThat(library.stemsForSong(songId)).hasSize(1)
    }

    @Test
    fun `hidden cue sources never surface in search, either tier`() = runBlocking<Unit> {
        val rootId = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main"))
        val folderId = db.folderDao().upsert(Folder(rootId = rootId, relPath = ""))
        song(rootId, folderId, "Concert Full", isCueSource = true)
        song(rootId, folderId, "Concert Opener")

        assertThat(search.searchSongs("concert").map { it.title }).containsExactly("Concert Opener")
        // Typo forces the fuzzy fallback (getAllActive).
        assertThat(search.searchSongs("cocnert full").map { it.title }).doesNotContain("Concert Full")
        assertThat(db.songDao().getAllActive().map { it.title }).containsExactly("Concert Opener")
    }
}
