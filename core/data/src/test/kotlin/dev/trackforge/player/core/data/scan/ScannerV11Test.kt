package dev.trackforge.player.core.data.scan

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.CompilationMode
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.FolderRule
import dev.trackforge.player.core.model.RatingSource
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.TagMaskJson
import dev.trackforge.player.core.model.TagValueField
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Scanner behaviour that depends on schema v11: rule exclusion (§5 [R5-19], BN-067), rating
 * source carry-over (§5 [R5-31]), `song_tag_values` upkeep (§5 [R5-28]), `folder_rules` seeding
 * of regenerated folders (§4) and the variant/stem (size, mtime) quick diff (§5 [R5-10], BN-069).
 */
@RunWith(RobolectricTestRunner::class)
class ScannerV11Test {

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

    private suspend fun mainRoot(rootKey: String? = null): Long =
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", rootKey = rootKey))

    private val library = mapOf(
        "main" to listOf(dir("main/Live", "Live"), dir("main/Studio", "Studio"), file("main/Short.flac", "Short.flac")),
        "main/Live" to listOf(file("main/Live/l.flac", "l.flac")),
        "main/Studio" to listOf(file("main/Studio/keep.flac", "keep.flac"), file("main/Studio/demo.flac", "demo.flac")),
    )

    @Test
    fun `files dropped by a rule are excluded, not missing, and come back with the same id`() = runBlocking<Unit> {
        mainRoot()
        val extractor = CountingTagExtractor(mapOf("main/Short.flac" to tags(durationMs = 5_000)))
        db.scanner(FakeFileTreeSource(library), tagExtractor = extractor).scanAll()
        val before = db.songDao().observeAll().first().associateBy { it.relPath }
        assertThat(before.keys).containsExactly("Live/l.flac", "Studio/keep.flac", "Studio/demo.flac", "Short.flac")
        db.songDao().setFavorite(before.getValue("Live/l.flac").id, true)

        val ruled = fakeSettingsRepository(
            ignorePatterns = listOf("Live/", "demo*"),
            minimumDurationFilterEnabled = true,
            minimumDurationSeconds = 30,
        )
        val report = db.scanner(FakeFileTreeSource(library), tagExtractor = extractor, settings = ruled).scanAll(ScanMode.QUICK)

        assertThat(report.markedExcluded).isEqualTo(3)
        assertThat(report.markedMissing).isEqualTo(0)
        assertThat(db.songDao().observeAll().first().map { it.relPath }).containsExactly("Studio/keep.flac")
        // Hidden everywhere, but absent from the Health Missing files bucket (R5-19).
        assertThat(db.songDao().observeMissing().first()).isEmpty()
        val excluded = db.songDao().getByRootForScan(before.getValue("Short.flac").rootId!!).filter { it.excluded }
        assertThat(excluded.map { it.relPath }).containsExactly("Live/l.flac", "Studio/demo.flac", "Short.flac")
        assertThat(excluded.none { it.missing }).isTrue()

        // The rule stops matching: same rows, user data intact.
        db.scanner(FakeFileTreeSource(library), tagExtractor = extractor).scanAll(ScanMode.QUICK)
        val after = db.songDao().observeAll().first().associateBy { it.relPath }
        assertThat(after.keys).isEqualTo(before.keys)
        after.forEach { (path, song) -> assertThat(song.id).isEqualTo(before.getValue(path).id) }
        assertThat(after.getValue("Live/l.flac").favorite).isTrue()
        assertThat(after.values.none { it.excluded || it.missing }).isTrue()
    }

    @Test
    fun `a nomedia folder excludes its known songs and a deleted file is still missing`() = runBlocking<Unit> {
        val rootId = mainRoot()
        val tree = mapOf(
            "main" to listOf(dir("main/A", "A"), file("main/Gone.flac", "Gone.flac")),
            "main/A" to listOf(file("main/A/a.flac", "a.flac")),
        )
        db.scanner(FakeFileTreeSource(tree)).scanAll()

        val later = mapOf(
            "main" to listOf(dir("main/A", "A")),
            "main/A" to listOf(file("main/A/.nomedia", ".nomedia"), file("main/A/a.flac", "a.flac")),
        )
        db.scanner(FakeFileTreeSource(later)).scanAll(ScanMode.QUICK)

        val rows = db.songDao().getByRootForScan(rootId).associateBy { it.relPath }
        assertThat(rows.getValue("A/a.flac").excluded).isTrue()
        assertThat(rows.getValue("A/a.flac").missing).isFalse()
        assertThat(rows.getValue("Gone.flac").missing).isTrue()
        assertThat(db.songDao().observeMissing().first().map { it.relPath }).containsExactly("Gone.flac")
    }

    @Test
    fun `a row the old scanner marked missing for a rule is reclassified as excluded`() = runBlocking<Unit> {
        val rootId = mainRoot()
        db.scanner(FakeFileTreeSource(library)).scanAll()
        val live = db.songDao().observeAll().first().single { it.relPath == "Live/l.flac" }
        db.songDao().markMissing(listOf(live.id)) // BN-067 behaviour

        db.scanner(FakeFileTreeSource(library), settings = fakeSettingsRepository(ignorePatterns = listOf("Live/")))
            .scanAll(ScanMode.QUICK)

        val row = db.songDao().getByRootForScan(rootId).single { it.id == live.id }
        assertThat(row.excluded).isTrue()
        assertThat(row.missing).isFalse()
    }

    @Test
    fun `an excluded song does not block a new file with the same normKey`() = runBlocking<Unit> {
        mainRoot()
        val tree = mapOf(
            "main" to listOf(dir("main/A", "A")),
            "main/A" to listOf(file("main/A/Song.flac", "Song.flac", size = 1)),
        )
        db.scanner(FakeFileTreeSource(tree)).scanAll()
        // Song.flac is now ignored, and Song.mp3 (same normKey) appears.
        val next = mapOf(
            "main" to listOf(dir("main/A", "A")),
            "main/A" to listOf(file("main/A/Song.flac", "Song.flac", size = 1), file("main/A/Song.mp3", "Song.mp3", size = 2)),
        )
        db.scanner(FakeFileTreeSource(next), settings = fakeSettingsRepository(ignorePatterns = listOf("*.flac")))
            .scanAll(ScanMode.QUICK)

        assertThat(db.songDao().observeAll().first().map { it.relPath }).containsExactly("A/Song.mp3")
    }

    @Test
    fun `a user rating keeps its USER source across a full rescan`() = runBlocking<Unit> {
        mainRoot()
        db.scanner(FakeFileTreeSource(library)).scanAll()
        val song = db.songDao().observeAll().first().first()
        db.songDao().setRating(song.id, 7, 1_234L)

        db.scanner(FakeFileTreeSource(library)).scanAll(ScanMode.FULL)

        val after = db.songDao().getById(song.id)!!
        assertThat(after.rating).isEqualTo(7)
        assertThat(after.ratingSource).isEqualTo(RatingSource.USER)
        assertThat(after.ratingUpdatedAt).isEqualTo(1_234L)
    }

    @Test
    fun `song_tag_values follow the scalar tag columns`() = runBlocking<Unit> {
        mainRoot()
        val tree = mapOf("main" to listOf(file("main/s.flac", "s.flac")))
        val first = CountingTagExtractor(default = tags(title = "S", artist = "Band"))
        db.scanner(FakeFileTreeSource(tree), tagExtractor = first).scanAll()
        val id = db.songDao().observeAll().first().single().id
        assertThat(db.songTagValueDao().getForSong(id).map { it.field to it.value })
            .containsExactly(TagValueField.ARTIST to "Band")

        val second = CountingTagExtractor(default = tags(title = "S", artist = null))
        db.scanner(FakeFileTreeSource(tree), tagExtractor = second).scanAll(ScanMode.FULL)
        assertThat(db.songTagValueDao().getForSong(id)).isEmpty()
    }

    @Test
    fun `a regenerated folder row starts with its stored folder rule`() = runBlocking<Unit> {
        val rootId = mainRoot(rootKey = "primary:Music")
        db.folderRuleDao().upsert(
            FolderRule(
                rootKey = "primary:Music",
                relPath = "Private",
                flags = FolderFlag.PRIVATE.bit,
                flagsRecursive = FolderFlag.PRIVATE.bit,
                tagMask = TagMaskJson.encode(setOf(TagMaskField.GENRE)),
                compilationMode = CompilationMode.NEVER,
            ),
        )
        val tree = mapOf(
            "main" to listOf(dir("main/Private", "Private")),
            "main/Private" to listOf(file("main/Private/p.flac", "p.flac")),
        )
        db.scanner(FakeFileTreeSource(tree)).scanAll()

        val folder = db.folderDao().findByRelPath(rootId, "Private")!!
        assertThat(folder.flags).isEqualTo(FolderFlag.PRIVATE.bit)
        assertThat(folder.flagsRecursive).isEqualTo(FolderFlag.PRIVATE.bit)
        assertThat(folder.disabledTagFields).containsExactly(TagMaskField.GENRE)
        assertThat(folder.compilationMode).isEqualTo(CompilationMode.NEVER)
    }

    @Test
    fun `instrumental and stem quick scans diff by size and mtime and record stats`() = runBlocking<Unit> {
        mainRoot()
        db.rootDao().upsert(Root(type = RootType.INSTRUMENTAL, treeUri = "inst", sortOrder = 1))
        db.rootDao().upsert(Root(type = RootType.STEMS, treeUri = "stems", sortOrder = 2))
        fun tree(instSize: Long, bassSize: Long) = mapOf(
            "main" to listOf(file("main/Song.flac", "Song.flac")),
            "inst" to listOf(file("inst/Song (Instrumental).flac", "Song (Instrumental).flac", size = instSize)),
            "stems" to listOf(dir("stems/Song", "Song")),
            "stems/Song" to listOf(file("stems/Song/bass.flac", "bass.flac", size = bassSize)),
        )
        val extractor = CountingTagExtractor()
        db.scanner(FakeFileTreeSource(tree(100, 200)), tagExtractor = extractor).scanAll(ScanMode.QUICK)
        val songId = db.songDao().observeAll().first().single().id
        val variant = db.variantDao().getBySong(songId).single()
        assertThat(variant.fileSize).isEqualTo(100)
        assertThat(variant.fileMtime).isEqualTo(1_700_000_000L)
        val stem = db.stemDao().getAll().single()
        assertThat(stem.fileSize).isEqualTo(200)

        // Unchanged: nothing re-read.
        extractor.reads.clear()
        db.scanner(FakeFileTreeSource(tree(100, 200)), tagExtractor = extractor).scanAll(ScanMode.QUICK)
        assertThat(extractor.reads).isEmpty()

        // Re-encoded in place (same docUri, new size): QUICK now re-reads both.
        db.scanner(FakeFileTreeSource(tree(101, 201)), tagExtractor = extractor).scanAll(ScanMode.QUICK)
        assertThat(extractor.reads).containsExactly("inst/Song (Instrumental).flac", "stems/Song/bass.flac")
        assertThat(db.variantDao().getBySong(songId).single().fileSize).isEqualTo(101)
        assertThat(db.stemDao().getAll().single().fileSize).isEqualTo(201)
    }

    @Test
    fun `pre-v11 variant and stem rows get their stats recorded without a tag read`() = runBlocking<Unit> {
        mainRoot()
        db.rootDao().upsert(Root(type = RootType.INSTRUMENTAL, treeUri = "inst", sortOrder = 1))
        db.rootDao().upsert(Root(type = RootType.STEMS, treeUri = "stems", sortOrder = 2))
        val tree = mapOf(
            "main" to listOf(file("main/Song.flac", "Song.flac")),
            "inst" to listOf(file("inst/Song (Instrumental).flac", "Song (Instrumental).flac", size = 100)),
            "stems" to listOf(dir("stems/Song", "Song")),
            "stems/Song" to listOf(file("stems/Song/bass.flac", "bass.flac", size = 200)),
        )
        val extractor = CountingTagExtractor()
        db.scanner(FakeFileTreeSource(tree), tagExtractor = extractor).scanAll(ScanMode.QUICK)
        val songId = db.songDao().observeAll().first().single().id
        // Simulate migrated rows: stats NULL.
        db.variantDao().upsert(db.variantDao().getBySong(songId).single().copy(fileSize = null, fileMtime = null))
        val stem = db.stemDao().getAll().single()
        db.stemDao().upsertAll(listOf(stem.copy(fileSize = null, fileMtime = null)))

        extractor.reads.clear()
        db.scanner(FakeFileTreeSource(tree), tagExtractor = extractor).scanAll(ScanMode.QUICK)

        assertThat(extractor.reads).isEmpty()
        assertThat(db.variantDao().getBySong(songId).single().fileSize).isEqualTo(100)
        assertThat(db.stemDao().getAll().single().fileSize).isEqualTo(200)
    }
}
