package dev.trackforge.player.core.data.health

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.data.scan.FakeFileTreeSource
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.TreeQueryException
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.data.scan.FolderScanner
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.data.scan.FailingTagExtractor
import dev.trackforge.player.core.data.scan.NullTagExtractor
import dev.trackforge.player.core.data.scan.TagExtractor
import dev.trackforge.player.core.data.scan.dir
import dev.trackforge.player.core.data.scan.file
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.VariantType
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
        val repository = healthRepository()
        repository.ignoreIssue(issues.single().id)
        scannerFor(tree).scanAll()

        assertThat(repository.observeIssues().first()).isEmpty()
        assertThat(db.libraryHealthDao().getAll().single().ignored).isTrue()
    }

    @Test
    fun `locate missing song restores it under the new uri`() = runBlocking {
        val songId = db.songDao().upsert(
            Song(
                folderId = 0,
                normKey = "artist/gone",
                fileName = "Gone.flac",
                docUri = "old://gone",
                title = "Gone",
                artist = "Artist",
                albumArtist = null,
                album = null,
                missing = true,
            ),
        )
        val repository = healthRepository()
        repository.locateSong(songId, "new://found", "Found.flac")

        val song = db.songDao().getById(songId)!!
        assertThat(song.missing).isFalse()
        assertThat(song.docUri).isEqualTo("new://found")
        assertThat(song.fileName).isEqualTo("Found.flac")
        assertThat(repository.observeMissingSongs().first()).isEmpty()
    }

    @Test
    fun `rebind orphan instrumental attaches a variant and survives rescan`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        val instRootId = db.rootDao().upsert(Root(type = RootType.INSTRUMENTAL, treeUri = "inst", sortOrder = 1))
        val tree = mapOf(
            "main" to listOf(file("main/Other Song.flac", "Other Song.flac")),
            "inst" to listOf(file("inst/Song (Instrumental).flac", "Song (Instrumental).flac")),
        )
        scannerFor(tree).scanAll()

        val main = db.songDao().observeAll().first().single()
        val orphan = db.libraryHealthDao().getAll().single { it.type == HealthIssueType.ORPHAN_INSTRUMENTAL }
        healthRepository().rebindOrphan(orphan.id, main.id)

        val rebound = db.variantDao().getBySong(main.id).single()
        assertThat(rebound.docUri).isEqualTo("inst/Song (Instrumental).flac")
        // §4 identity is recorded on rebind too, so per-root enable applies to it.
        assertThat(rebound.rootId).isEqualTo(instRootId)
        assertThat(rebound.relPath).isEqualTo("Song (Instrumental).flac")
        assertThat(db.libraryHealthDao().getAll()).isEmpty()

        scannerFor(tree).scanAll()
        assertThat(db.libraryHealthDao().getAll()).isEmpty()
        assertThat(db.variantDao().getBySong(main.id).single().type).isEqualTo(VariantType.INSTRUMENTAL)
    }

    @Test
    fun `rebind orphan stem set attaches stems and survives rescan`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        val stemsRootId = db.rootDao().upsert(Root(type = RootType.STEMS, treeUri = "stems", sortOrder = 1))
        val tree = mapOf(
            "main" to listOf(file("main/Other Song.flac", "Other Song.flac")),
            "stems" to listOf(dir("stems/Song (Stems)", "Song (Stems)")),
            "stems/Song (Stems)" to listOf(
                file("stems/Song (Stems)/drums.flac", "drums.flac"),
                file("stems/Song (Stems)/bass.flac", "bass.flac"),
            ),
        )
        scannerFor(tree).scanAll()

        val main = db.songDao().observeAll().first().single()
        val orphan = db.libraryHealthDao().getAll().single { it.type == HealthIssueType.ORPHAN_STEM_SET }
        healthRepository(tree).rebindOrphan(orphan.id, main.id)

        val set = db.stemSetDao().getBySong(main.id)!!
        assertThat(set.dirDocUri).isEqualTo("stems/Song (Stems)")
        assertThat(set.rootId).isEqualTo(stemsRootId)
        assertThat(db.stemDao().getByStemSet(set.id).map { it.rawName }).containsExactly("drums", "bass")
        assertThat(db.stemDao().getByStemSet(set.id).map { it.relPath })
            .containsExactly("Song (Stems)/drums.flac", "Song (Stems)/bass.flac")
        assertThat(db.libraryHealthDao().getAll()).isEmpty()

        scannerFor(tree).scanAll()
        assertThat(db.libraryHealthDao().getAll()).isEmpty()
        assertThat(db.stemSetDao().getBySong(main.id)?.dirDocUri).isEqualTo("stems/Song (Stems)")
    }

    @Test
    fun `rebind of an unreadable stem folder writes nothing and keeps the Health row`() = runBlocking<Unit> {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        db.rootDao().upsert(Root(type = RootType.STEMS, treeUri = "stems", sortOrder = 1))
        val tree = mapOf(
            "main" to listOf(file("main/Other Song.flac", "Other Song.flac")),
            "stems" to listOf(dir("stems/Song (Stems)", "Song (Stems)")),
            "stems/Song (Stems)" to listOf(file("stems/Song (Stems)/drums.flac", "drums.flac")),
        )
        scannerFor(tree).scanAll()
        val main = db.songDao().observeAll().first().single()
        val orphan = db.libraryHealthDao().getAll().single { it.type == HealthIssueType.ORPHAN_STEM_SET }

        // The stems tree became unreadable (revoked grant) between the scan and the tap.
        val revoked = FakeFileTreeSource(
            tree,
            failing = mapOf("stems/Song (Stems)" to TreeQueryException.Kind.PERMISSION_LOST),
        )
        healthRepository(source = revoked).rebindOrphan(orphan.id, main.id)

        assertThat(db.stemSetDao().getBySong(main.id)).isNull()
        assertThat(db.libraryHealthDao().getById(orphan.id)).isNotNull()
    }

    @Test
    fun `name-colliding stems in a matched set flag unmatched, winner is mixed, ignore survives`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        db.rootDao().upsert(Root(type = RootType.STEMS, treeUri = "stems", sortOrder = 1))
        val tree = mapOf(
            "main" to listOf(file("main/Song.flac", "Song.flac")),
            "stems" to listOf(dir("stems/Song", "Song")),
            "stems/Song" to listOf(
                file("stems/Song/drums.flac", "drums.flac"),
                file("stems/Song/Song (Drums).flac", "Song (Drums).flac"),
                file("stems/Song/bass.flac", "bass.flac"),
            ),
        )

        scannerFor(tree).scanAll()

        val song = db.songDao().observeAll().first().single()
        val set = db.stemSetDao().getBySong(song.id)!!
        assertThat(db.stemDao().getByStemSet(set.id).map { it.rawName })
            .containsExactly("drums", "bass")

        val unmatched = db.libraryHealthDao().getAll().single()
        assertThat(unmatched.type).isEqualTo(HealthIssueType.UNMATCHED_STEM_FILE)
        assertThat(unmatched.docUri).isEqualTo("stems/Song/Song (Drums).flac")

        healthRepository().ignoreIssue(unmatched.id)
        scannerFor(tree).scanAll()
        assertThat(healthRepository().observeIssues().first()).isEmpty()
        assertThat(db.libraryHealthDao().getAll().single().ignored).isTrue()
    }

    @Test
    fun `decode failure flags the song and clears when a later scan can decode`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        val tree = mapOf("main" to listOf(file("main/Broken.flac", "Broken.flac")))

        FolderScanner(
            fileTreeSource = FakeFileTreeSource(tree),
            tagExtractor = FailingTagExtractor(),
            rootDao = db.rootDao(),
            folderDao = db.folderDao(),
            songDao = db.songDao(),
            variantDao = db.variantDao(),
            stemSetDao = db.stemSetDao(),
            stemDao = db.stemDao(),
            stemRegistryDao = db.stemRegistryDao(),
            settingsRepository = DefaultSettingsRepository(db.settingsDao()),
            libraryHealthDao = db.libraryHealthDao(),
        ).scanAll()

        val song = db.songDao().observeAll().first().single()
        assertThat(song.fileName).isEqualTo("Broken.flac")
        val issue = db.libraryHealthDao().getAll().single()
        assertThat(issue.type).isEqualTo(HealthIssueType.DECODE_FAILURE)
        assertThat(issue.docUri).isEqualTo("main/Broken.flac")
        assertThat(issue.songId).isEqualTo(song.id)

        scannerFor(tree).scanAll()
        assertThat(db.libraryHealthDao().getAll()).isEmpty()
        assertThat(db.songDao().observeAll().first()).hasSize(1)
    }

    @Test
    fun `garbage cue and missing referenced audio are broken cues, a valid sheet clears`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        val garbage = mapOf(
            "main" to listOf(
                file("main/Album.flac", "Album.flac"),
                file("main/Album.cue", "Album.cue"),
            ),
        )
        val garbageContents = mapOf("main/Album.cue" to "this is not a cue sheet".toByteArray())

        FolderScanner(
            fileTreeSource = FakeFileTreeSource(garbage, garbageContents),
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
        ).scanAll()

        val garbageIssue = db.libraryHealthDao().getAll().single()
        assertThat(garbageIssue.type).isEqualTo(HealthIssueType.BROKEN_CUE)
        assertThat(garbageIssue.docUri).isEqualTo("main/Album.cue")

        val missingAudio = mapOf(
            "main" to listOf(file("main/Album.cue", "Album.cue")),
        )
        val missingContents = mapOf(
            "main/Album.cue" to """
                FILE "Missing.flac" WAVE
                  TRACK 01 AUDIO
                    TITLE "Intro"
                    INDEX 01 00:00:00
            """.trimIndent().toByteArray(),
        )
        FolderScanner(
            fileTreeSource = FakeFileTreeSource(missingAudio, missingContents),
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
        ).scanAll()

        val missingIssue = db.libraryHealthDao().getAll().single { it.type == HealthIssueType.BROKEN_CUE }
        assertThat(missingIssue.docUri).isEqualTo("main/Album.cue")

        val validCue = """
            FILE "Album.flac" WAVE
              TRACK 01 AUDIO
                TITLE "Intro"
                INDEX 01 00:00:00
        """.trimIndent()
        FolderScanner(
            fileTreeSource = FakeFileTreeSource(garbage, mapOf("main/Album.cue" to validCue.toByteArray())),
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
        ).scanAll()

        assertThat(db.libraryHealthDao().getAll().filter { it.type == HealthIssueType.BROKEN_CUE }).isEmpty()
        assertThat(db.songDao().observeAll().first().any { it.isCueChild }).isTrue()
    }

    @Test
    fun `folder cover is artSource and keeps the song out of the no-art bucket`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        val tree = mapOf(
            "main" to listOf(
                file("main/Song.flac", "Song.flac"),
                file("main/cover.jpg", "cover.jpg"),
                file("main/photo.png", "photo.png"),
            ),
        )
        scannerFor(tree).scanAll()

        val song = db.songDao().observeAll().first().single()
        assertThat(song.artSource).isEqualTo("main/cover.jpg")
        assertThat(healthRepository().observeNoArtSongs().first()).isEmpty()
    }

    @Test
    fun `no folder art and no embedded picture is the no-art health bucket`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        val tree = mapOf("main" to listOf(file("main/Bare.flac", "Bare.flac")))
        scannerFor(tree).scanAll()

        val song = db.songDao().observeAll().first().single()
        assertThat(song.artSource).isEqualTo(ArtSource.NONE)
        assertThat(healthRepository().observeNoArtSongs().first().map { it.id })
            .containsExactly(song.id)
        Unit
    }

    @Test
    fun `embedded art wins over cover jpg on the same scan`() = runBlocking {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        val tree = mapOf(
            "main" to listOf(
                file("main/Song.flac", "Song.flac"),
                file("main/cover.jpg", "cover.jpg"),
            ),
        )
        val tags = object : TagExtractor {
            override suspend fun extract(docUri: String) =
                NullTagExtractor().extract(docUri)!!.copy(hasEmbeddedArt = true)
        }
        FolderScanner(
            fileTreeSource = FakeFileTreeSource(tree),
            tagExtractor = tags,
            rootDao = db.rootDao(),
            folderDao = db.folderDao(),
            songDao = db.songDao(),
            variantDao = db.variantDao(),
            stemSetDao = db.stemSetDao(),
            stemDao = db.stemDao(),
            stemRegistryDao = db.stemRegistryDao(),
            settingsRepository = DefaultSettingsRepository(db.settingsDao()),
            libraryHealthDao = db.libraryHealthDao(),
        ).scanAll()

        val song = db.songDao().observeAll().first().single()
        assertThat(song.artSource).isEqualTo(ArtSource.embedded("main/Song.flac"))
        assertThat(healthRepository().observeNoArtSongs().first()).isEmpty()
    }

    private fun healthRepository(
        tree: Map<String, List<FileTreeEntry>> = emptyMap(),
        source: FileTreeSource = FakeFileTreeSource(tree),
    ) =
        DefaultLibraryHealthRepository(
            libraryHealthDao = db.libraryHealthDao(),
            songDao = db.songDao(),
            variantDao = db.variantDao(),
            stemSetDao = db.stemSetDao(),
            stemDao = db.stemDao(),
            stemRegistryDao = db.stemRegistryDao(),
            fileTreeSource = source,
        )
}
