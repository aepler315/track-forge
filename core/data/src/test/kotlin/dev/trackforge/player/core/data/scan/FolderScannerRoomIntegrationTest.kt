package dev.trackforge.player.core.data.scan

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.folders.VariantMapping
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.database.DefaultStemRegistry
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.settings.DefaultSettingsRepository
import dev.trackforge.player.core.settings.SettingsKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * FolderScannerTest mocks every DAO, so it never exercises real SQLite — the TypeConverters,
 * the @Upsert-by-docUri rescan identity, or registry seeding. This runs the same pipeline
 * against a real in-memory Room database (Robolectric-backed since Room needs an Android Context)
 * to catch exactly the class of bug that only shows up on an actual round-trip.
 */
@RunWith(RobolectricTestRunner::class)
class FolderScannerRoomIntegrationTest {

    private val mainRoot = Root(type = RootType.MAIN, treeUri = "main")
    private val instrumentalRoot = Root(type = RootType.INSTRUMENTAL, treeUri = "inst")
    private val stemsRoot = Root(type = RootType.STEMS, treeUri = "stems")

    private val tree = mapOf(
        "main" to listOf(dir("main/Artist", "Artist")),
        "main/Artist" to listOf(file("main/Artist/Mr. Brightside.flac", "Mr. Brightside.flac")),
        "inst" to listOf(dir("inst/Artist (Instrumental)", "Artist (Instrumental)")),
        "inst/Artist (Instrumental)" to listOf(
            file("inst/Artist (Instrumental)/Mr. Brightside (Instrumental).flac", "Mr. Brightside (Instrumental).flac"),
        ),
        "stems" to listOf(dir("stems/Artist (Stems)", "Artist (Stems)")),
        "stems/Artist (Stems)" to listOf(dir("stems/Artist (Stems)/Mr. Brightside (Stems)", "Mr. Brightside (Stems)")),
        "stems/Artist (Stems)/Mr. Brightside (Stems)" to listOf(
            file("stems/.../Mr. Brightside (Bass).flac", "Mr. Brightside (Bass).flac"),
            file("stems/.../Mr. Brightside (Vocals).flac", "Mr. Brightside (Vocals).flac"),
        ),
    )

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
    fun `scanAll persists matched song, instrumental variant, and stems through real Room`() = runBlocking<Unit> {
        db.rootDao().upsert(mainRoot)
        db.rootDao().upsert(instrumentalRoot)
        db.rootDao().upsert(stemsRoot)

        val scanner = FolderScanner(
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

        // Registry starts empty in this real DB — exercises FolderScanner's seed-if-empty fallback,
        // not the (fire-and-forget, not present here) DatabaseModule onCreate callback.
        assertThat(db.stemRegistryDao().observeAll().first()).isEmpty()

        scanner.scanAll()

        val songs = db.songDao().observeAll().first()
        assertThat(songs).hasSize(1)
        val song = songs.single()
        assertThat(song.normKey).isEqualTo("artist/mr. brightside")
        assertThat(song.title).isEqualTo("Mr. Brightside")

        val variants = db.variantDao().observeBySong(song.id).first()
        assertThat(variants).hasSize(1)
        assertThat(variants.single().docUri).contains("Instrumental")

        val stemSet = db.stemSetDao().getBySong(song.id)
        assertThat(stemSet).isNotNull()
        val stems = db.stemDao().observeByStemSet(stemSet!!.id).first()
        assertThat(stems.map { it.canonicalName }).containsExactly("Bass", "Vocals")

        // Rescanning must update the same rows, not duplicate them (upsert-by-docUri identity).
        scanner.scanAll()
        assertThat(db.songDao().observeAll().first()).hasSize(1)
        assertThat(db.stemDao().observeByStemSet(stemSet.id).first()).hasSize(2)
    }

    @Test
    fun `a vanished file is marked missing on rescan and resurrected when it returns`() = runBlocking<Unit> {
        db.rootDao().upsert(mainRoot)
        fun scannerFor(currentTree: Map<String, List<FileTreeEntry>>) = FolderScanner(
            fileTreeSource = FakeFileTreeSource(currentTree),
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
        val fullTree = mapOf(
            "main" to listOf(dir("main/Artist", "Artist")),
            "main/Artist" to listOf(
                file("main/Artist/Keeper.flac", "Keeper.flac"),
                file("main/Artist/Goner.flac", "Goner.flac"),
            ),
        )
        val treeWithoutGoner = mapOf(
            "main" to listOf(dir("main/Artist", "Artist")),
            "main/Artist" to listOf(file("main/Artist/Keeper.flac", "Keeper.flac")),
        )

        scannerFor(fullTree).scanAll()
        assertThat(db.songDao().observeAll().first()).hasSize(2)

        // File disappears: row is flagged missing (kept for history), and browse no longer shows it.
        scannerFor(treeWithoutGoner).scanAll()
        val afterVanish = db.songDao().observeAll().first()
        assertThat(afterVanish.map { it.fileName }).containsExactly("Keeper.flac")
        val gonerId = db.songDao().findByDocUri("main/Artist/Goner.flac")!!.id
        assertThat(db.songDao().getById(gonerId)!!.missing).isTrue()

        // File returns: same row resurrects rather than duplicating.
        scannerFor(fullTree).scanAll()
        val afterReturn = db.songDao().observeAll().first()
        assertThat(afterReturn.map { it.fileName }).containsExactly("Keeper.flac", "Goner.flac")
        assertThat(db.songDao().getById(gonerId)!!.missing).isFalse()
    }

    @Test
    fun `scanAll reads the instrumental suffix from settings, not a hardcoded default`() = runBlocking<Unit> {
        val customTree = mapOf(
            "main" to listOf(file("main/Song.flac", "Song.flac")),
            "inst" to listOf(file("inst/Song (Inst Version).flac", "Song (Inst Version).flac")),
        )
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main"))
        db.rootDao().upsert(Root(type = RootType.INSTRUMENTAL, treeUri = "inst"))

        val settingsRepository = DefaultSettingsRepository(db.settingsDao())
        settingsRepository.setInstrumentalSuffixes(listOf(" (Inst Version)"))

        val scanner = FolderScanner(
            fileTreeSource = FakeFileTreeSource(customTree),
            tagExtractor = NullTagExtractor(),
            rootDao = db.rootDao(),
            folderDao = db.folderDao(),
            songDao = db.songDao(),
            variantDao = db.variantDao(),
            stemSetDao = db.stemSetDao(),
            stemDao = db.stemDao(),
            stemRegistryDao = db.stemRegistryDao(),
            settingsRepository = settingsRepository,
            libraryHealthDao = db.libraryHealthDao(),
        )

        scanner.scanAll()

        val song = db.songDao().observeAll().first().single()
        // Would be zero if the scanner still used VariantMatching.DEFAULT_INSTRUMENTAL_SUFFIXES.
        assertThat(db.variantDao().observeBySong(song.id).first()).hasSize(1)
    }

    @Test
    fun `per-root mapping does not attach an inst tree pinned to a different main`() = runBlocking<Unit> {
        val mainA = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        val mainB = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "other", sortOrder = 1))
        db.rootDao().upsert(
            Root(type = RootType.INSTRUMENTAL, treeUri = "inst", sortOrder = 2, mappedMainRootId = mainB),
        )
        val settingsRepository = DefaultSettingsRepository(db.settingsDao())
        settingsRepository.setValue(SettingsKeys.VARIANT_MAPPING, VariantMapping.PER_ROOT)
        val tree = mapOf(
            "main" to listOf(file("main/Song.flac", "Song.flac")),
            "other" to emptyList(),
            "inst" to listOf(file("inst/Song (Instrumental).flac", "Song (Instrumental).flac")),
        )
        val scanner = FolderScanner(
            fileTreeSource = FakeFileTreeSource(tree),
            tagExtractor = NullTagExtractor(),
            rootDao = db.rootDao(),
            folderDao = db.folderDao(),
            songDao = db.songDao(),
            variantDao = db.variantDao(),
            stemSetDao = db.stemSetDao(),
            stemDao = db.stemDao(),
            stemRegistryDao = db.stemRegistryDao(),
            settingsRepository = settingsRepository,
            libraryHealthDao = db.libraryHealthDao(),
        )

        scanner.scanAll()
        val song = db.songDao().observeAll().first().single()
        assertThat(db.variantDao().observeBySong(song.id).first()).isEmpty()
        assertThat(db.libraryHealthDao().getAll().map { it.type }).contains(HealthIssueType.ORPHAN_INSTRUMENTAL)

        val inst = db.rootDao().getAll().single { it.type == RootType.INSTRUMENTAL }
        db.rootDao().upsert(inst.copy(mappedMainRootId = mainA))
        scanner.scanAll()
        assertThat(db.variantDao().observeBySong(song.id).first()).hasSize(1)
        assertThat(db.libraryHealthDao().getAll()).isEmpty()
    }

    private fun realScanner(tree: Map<String, List<FileTreeEntry>>) = FolderScanner(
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
    fun `scan records portable identity on songs, variants, stem sets and stems`() = runBlocking<Unit> {
        val mainId = db.rootDao().upsert(mainRoot)
        val instId = db.rootDao().upsert(instrumentalRoot)
        val stemsId = db.rootDao().upsert(stemsRoot)

        realScanner(tree).scanAll()

        val song = db.songDao().observeAll().first().single()
        assertThat(song.rootId).isEqualTo(mainId)
        assertThat(song.relPath).isEqualTo("Artist/Mr. Brightside.flac")
        assertThat(song.cueTrackNo).isEqualTo(0)
        assertThat(db.songDao().findByIdentity(mainId, "Artist/Mr. Brightside.flac", 0)?.id).isEqualTo(song.id)

        val variant = db.variantDao().getBySong(song.id).single()
        assertThat(variant.rootId).isEqualTo(instId)
        assertThat(variant.relPath).isEqualTo("Artist (Instrumental)/Mr. Brightside (Instrumental).flac")

        val stemSet = db.stemSetDao().getBySong(song.id)!!
        assertThat(stemSet.rootId).isEqualTo(stemsId)
        assertThat(db.stemDao().getByStemSet(stemSet.id).map { it.relPath }).containsExactly(
            "Artist (Stems)/Mr. Brightside (Stems)/Mr. Brightside (Bass).flac",
            "Artist (Stems)/Mr. Brightside (Stems)/Mr. Brightside (Vocals).flac",
        )
    }

    @Test
    fun `a changed SAF docUri for the same relPath keeps the song row and its user data`() = runBlocking<Unit> {
        db.rootDao().upsert(mainRoot)
        val before = mapOf(
            "main" to listOf(dir("main/Artist", "Artist")),
            "main/Artist" to listOf(file("main/Artist/Keeper.flac", "Keeper.flac")),
        )
        // Same tree, same names, different document-ID cache (e.g. provider re-keyed its IDs).
        val after = mapOf(
            "main" to listOf(dir("rekeyed/Artist", "Artist")),
            "rekeyed/Artist" to listOf(file("rekeyed/Artist/Keeper.flac", "Keeper.flac")),
        )

        realScanner(before).scanAll()
        val original = db.songDao().observeAll().first().single()
        db.songDao().setRating(original.id, 8, 1_000L)

        realScanner(after).scanAll()
        val all = db.songDao().getByRoot(original.rootId!!)
        assertThat(all).hasSize(1)
        val song = all.single()
        assertThat(song.id).isEqualTo(original.id)
        assertThat(song.docUri).isEqualTo("rekeyed/Artist/Keeper.flac")
        assertThat(song.missing).isFalse()
        assertThat(song.rating).isEqualTo(8)
    }

    @Test
    fun `relPath is stored NFC`() = runBlocking<Unit> {
        val mainId = db.rootDao().upsert(mainRoot)
        val nfd = "Café.flac"
        realScanner(mapOf("main" to listOf(file("main/$nfd", nfd)))).scanAll()
        assertThat(db.songDao().observeAll().first().single().relPath).isEqualTo("Café.flac")
        assertThat(db.songDao().findByIdentity(mainId, "Café.flac", 0)).isNotNull()
    }
}
