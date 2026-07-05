package dev.trackforge.player.core.data.health

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.data.scan.FakeFileTreeSource
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.FolderScanner
import dev.trackforge.player.core.data.scan.NullTagExtractor
import dev.trackforge.player.core.data.scan.dir
import dev.trackforge.player.core.data.scan.file
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.settings.DefaultSettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** §5 Library Health buckets + the §21.3 matcher-corpus duplicate-key case. */
@RunWith(RobolectricTestRunner::class)
class LibraryHealthRoomIntegrationTest {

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

    private fun scannerFor(tree: Map<String, List<FileTreeEntry>>) = FolderScanner(
        fileTreeSource = FakeFileTreeSource(tree),
        tagExtractor = NullTagExtractor(),
        rootDao = db.rootDao(),
        folderDao = db.folderDao(),
        songDao = db.songDao(),
        variantDao = db.variantDao(),
        stemSetDao = db.stemSetDao(),
        stemDao = db.stemDao(),
        stemRegistryDao = db.stemRegistryDao(),
        settingsRepository = DefaultSettingsRepository(db.settingsDao()),
        libraryHealthDao = db.libraryHealthDao(),
    )

    @Test
    fun `duplicate normKey - first root by sort order wins, loser flagged not added`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "primary", sortOrder = 0))
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "secondary", sortOrder = 1))
        val tree = mapOf(
            "primary" to listOf(dir("primary/Artist", "Artist")),
            "primary/Artist" to listOf(file("primary/Artist/Same Song.flac", "Same Song.flac")),
            "secondary" to listOf(dir("secondary/Artist", "Artist")),
            "secondary/Artist" to listOf(file("secondary/Artist/Same Song.flac", "Same Song.flac")),
        )

        scannerFor(tree).scanAll()

        val songs = db.songDao().observeAll().first()
        assertThat(songs).hasSize(1)
        assertThat(songs.single().docUri).isEqualTo("primary/Artist/Same Song.flac")

        val issues = db.libraryHealthDao().getAll()
        assertThat(issues).hasSize(1)
        val issue = issues.single()
        assertThat(issue.type).isEqualTo(HealthIssueType.DUPLICATE_MAIN)
        assertThat(issue.docUri).isEqualTo("secondary/Artist/Same Song.flac")
        assertThat(issue.songId).isEqualTo(songs.single().id)

        // Rescan: still one song, still one issue (insert-if-absent, no duplicates).
        scannerFor(tree).scanAll()
        assertThat(db.songDao().observeAll().first()).hasSize(1)
        assertThat(db.libraryHealthDao().getAll()).hasSize(1)
    }

    @Test
    fun `orphan instrumental is flagged, then resolved when its main appears`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        db.rootDao().upsert(Root(type = RootType.INSTRUMENTAL, treeUri = "inst", sortOrder = 1))
        val instOnly = mapOf(
            "main" to emptyList<FileTreeEntry>(),
            "inst" to listOf(file("inst/Song (Instrumental).flac", "Song (Instrumental).flac")),
        )
        val withMain = instOnly + mapOf(
            "main" to listOf(file("main/Song.flac", "Song.flac")),
        )

        scannerFor(instOnly).scanAll()
        val orphan = db.libraryHealthDao().getAll().single()
        assertThat(orphan.type).isEqualTo(HealthIssueType.ORPHAN_INSTRUMENTAL)
        assertThat(db.songDao().observeAll().first()).isEmpty()

        // Main appears: the orphan matches, the issue clears, the variant exists.
        scannerFor(withMain).scanAll()
        assertThat(db.libraryHealthDao().getAll()).isEmpty()
        val song = db.songDao().observeAll().first().single()
        assertThat(db.variantDao().observeBySong(song.id).first()).hasSize(1)
    }

    @Test
    fun `orphan stem set flags only leaf dirs with audio, and ignore survives rescans`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.STEMS, treeUri = "stems", sortOrder = 0))
        val tree = mapOf(
            // Artist-level dir has no direct audio — structure, not an orphan.
            "stems" to listOf(dir("stems/Artist (Stems)", "Artist (Stems)")),
            "stems/Artist (Stems)" to listOf(dir("stems/Artist (Stems)/Song (Stems)", "Song (Stems)")),
            "stems/Artist (Stems)/Song (Stems)" to listOf(
                file("stems/Artist (Stems)/Song (Stems)/Song (Bass).flac", "Song (Bass).flac"),
            ),
        )

        scannerFor(tree).scanAll()
        val issues = db.libraryHealthDao().getAll()
        assertThat(issues).hasSize(1)
        assertThat(issues.single().type).isEqualTo(HealthIssueType.ORPHAN_STEM_SET)
        assertThat(issues.single().relPath).isEqualTo("Artist (Stems)/Song (Stems)")

        // User ignores it; a rescan must not resurrect or un-ignore it.
        val repository = DefaultLibraryHealthRepository(db.libraryHealthDao(), db.songDao())
        repository.ignoreIssue(issues.single().id)
        scannerFor(tree).scanAll()

        assertThat(repository.observeIssues().first()).isEmpty()
        assertThat(db.libraryHealthDao().getAll().single().ignored).isTrue()
    }
}
