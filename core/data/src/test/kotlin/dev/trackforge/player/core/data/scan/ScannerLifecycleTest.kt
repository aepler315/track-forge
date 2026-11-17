package dev.trackforge.player.core.data.scan

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.folders.FolderTree
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.RootType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Plan v1.1 §5 scanner lifecycle through real Room: quick vs full diffing, availability and
 * missing-marking rules, move detection, folder pruning, scanner rules and the per-file query
 * budget.
 */
@RunWith(RobolectricTestRunner::class)
class ScannerLifecycleTest {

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

    private suspend fun mainRoot(treeUri: String = "main", sortOrder: Int = 0): Long =
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = treeUri, sortOrder = sortOrder))

    private val twoSongs = mapOf(
        "main" to listOf(dir("main/A", "A")),
        "main/A" to listOf(
            file("main/A/One.flac", "One.flac", size = 1_000),
            file("main/A/Two.flac", "Two.flac", size = 2_000),
        ),
    )

    // --- Quick vs full (scanner-quick-full-scan) ---

    @Test
    fun `quick rescan reads tags only for new or changed files, full rescan reads all`() = runBlocking<Unit> {
        mainRoot()
        val extractor = CountingTagExtractor()
        db.scanner(FakeFileTreeSource(twoSongs), tagExtractor = extractor).scanAll(ScanMode.QUICK)
        assertThat(extractor.reads).hasSize(2)

        // Unchanged tree: a quick scan reads nothing.
        extractor.reads.clear()
        val report = db.scanner(FakeFileTreeSource(twoSongs), tagExtractor = extractor).scanAll(ScanMode.QUICK)
        assertThat(extractor.reads).isEmpty()
        assertThat(report.tagReads).isEqualTo(0)
        assertThat(db.songDao().observeAll().first()).hasSize(2)

        // One file changed size, one moved mtime by exactly an hour (FAT/DST): only the first is re-read.
        val changed = mapOf(
            "main" to listOf(dir("main/A", "A")),
            "main/A" to listOf(
                file("main/A/One.flac", "One.flac", size = 1_001),
                file("main/A/Two.flac", "Two.flac", size = 2_000, mtime = 1_700_000_000L + 3_600_000L),
                file("main/A/Three.flac", "Three.flac", size = 3_000),
            ),
        )
        extractor.reads.clear()
        db.scanner(FakeFileTreeSource(changed), tagExtractor = extractor).scanAll(ScanMode.QUICK)
        assertThat(extractor.reads).containsExactly("main/A/One.flac", "main/A/Three.flac")

        // Full rescan re-reads every tag.
        extractor.reads.clear()
        db.scanner(FakeFileTreeSource(changed), tagExtractor = extractor).scanAll(ScanMode.FULL)
        assertThat(extractor.reads).hasSize(3)
    }

    @Test
    fun `quick scan refreshes the docUri cache of an unchanged file after a re-pick`() = runBlocking<Unit> {
        mainRoot()
        db.scanner(FakeFileTreeSource(twoSongs)).scanAll(ScanMode.QUICK)
        val before = db.songDao().observeAll().first().associateBy { it.relPath }

        val repicked = mapOf(
            "main" to listOf(dir("new/A", "A")),
            "new/A" to listOf(
                file("new/A/One.flac", "One.flac", size = 1_000),
                file("new/A/Two.flac", "Two.flac", size = 2_000),
            ),
        )
        val extractor = CountingTagExtractor()
        db.scanner(FakeFileTreeSource(repicked), tagExtractor = extractor).scanAll(ScanMode.QUICK)

        assertThat(extractor.reads).isEmpty()
        val after = db.songDao().observeAll().first().associateBy { it.relPath }
        assertThat(after.keys).containsExactly("A/One.flac", "A/Two.flac")
        assertThat(after.getValue("A/One.flac").id).isEqualTo(before.getValue("A/One.flac").id)
        assertThat(after.getValue("A/One.flac").docUri).isEqualTo("new/A/One.flac")
    }

    @Test
    fun `quick scan rebuilds an unchanged file whose normKey moved with the matcher settings`() = runBlocking<Unit> {
        mainRoot()
        val tree = mapOf(
            "main" to listOf(dir("main/A", "A")),
            "main/A" to listOf(file("main/A/01 Song.flac", "01 Song.flac", size = 1_000)),
        )
        db.scanner(FakeFileTreeSource(tree), settings = fakeSettingsRepository(lenientLeadingTrackNumbers = false))
            .scanAll(ScanMode.QUICK)
        val before = db.songDao().observeAll().first().single()

        val extractor = CountingTagExtractor()
        db.scanner(
            FakeFileTreeSource(tree),
            tagExtractor = extractor,
            settings = fakeSettingsRepository(lenientLeadingTrackNumbers = true),
        ).scanAll(ScanMode.QUICK)

        val after = db.songDao().observeAll().first().single()
        assertThat(after.id).isEqualTo(before.id)
        assertThat(after.normKey).isNotEqualTo(before.normKey)
        assertThat(extractor.reads).containsExactly("main/A/01 Song.flac")
    }

    @Test
    fun `a replacement with the same normKey becomes a song, not a duplicate of the vanished row`() = runBlocking<Unit> {
        mainRoot()
        val mp3 = mapOf(
            "main" to listOf(dir("main/A", "A")),
            "main/A" to listOf(file("main/A/Song.mp3", "Song.mp3", size = 1_000)),
        )
        db.scanner(FakeFileTreeSource(mp3)).scanAll()
        val old = db.songDao().observeAll().first().single()

        // Re-encoded in place: different size (no move pairing), same normKey (extension stripped).
        val flac = mapOf(
            "main" to listOf(dir("main/A", "A")),
            "main/A" to listOf(file("main/A/Song.flac", "Song.flac", size = 9_000)),
        )
        db.scanner(FakeFileTreeSource(flac)).scanAll(ScanMode.QUICK)

        val visible = db.songDao().observeAll().first()
        assertThat(visible.map { it.relPath }).containsExactly("A/Song.flac")
        assertThat(db.songDao().observeMissing().first().map { it.id }).containsExactly(old.id)
        assertThat(db.libraryHealthDao().getAll().filter { it.type == HealthIssueType.DUPLICATE_MAIN }).isEmpty()
    }

    @Test
    fun `songs of a removed (soft-disabled) root never block or capture a new root's files`() = runBlocking<Unit> {
        val oldRoot = mainRoot(treeUri = "old")
        val layout = { base: String ->
            mapOf(
                base to listOf(dir("$base/A", "A")),
                "$base/A" to listOf(file("$base/A/One.flac", "One.flac"), file("$base/A/Two.flac", "Two.flac")),
            )
        }
        db.scanner(FakeFileTreeSource(layout("old"))).scanAll()
        // LibraryRepository.removeRoot is exactly this soft-disable (R5-21).
        db.rootDao().setEnabled(oldRoot, false)

        mainRoot(treeUri = "new", sortOrder = 1)
        db.scanner(FakeFileTreeSource(layout("new"))).scanAll(ScanMode.QUICK)

        val visible = db.songDao().observeAll().first()
        assertThat(visible.map { it.docUri }).containsExactly("new/A/One.flac", "new/A/Two.flac")
        assertThat(db.libraryHealthDao().getAll().filter { it.type == HealthIssueType.DUPLICATE_MAIN }).isEmpty()
    }

    @Test
    fun `scan-on-launch throttle uses the newest lastSeenAt`() {
        val now = 10_000_000L
        assertThat(LibraryScanTriggers.shouldScanOnLaunch(null, now)).isTrue()
        assertThat(LibraryScanTriggers.shouldScanOnLaunch(now - 60_000, now)).isFalse()
        assertThat(LibraryScanTriggers.shouldScanOnLaunch(now - LibraryScanTriggers.LAUNCH_THROTTLE_MS, now)).isTrue()
        // A clock that went backwards never suppresses the scan.
        assertThat(LibraryScanTriggers.shouldScanOnLaunch(now + 60_000, now)).isTrue()
    }

    // --- Availability and missing marking (saf-permission-lifecycle, R5-04/R5-17) ---

    @Test
    fun `a successful enumeration marks vanished files missing and records lastSeenAt`() = runBlocking<Unit> {
        val rootId = mainRoot()
        db.scanner(FakeFileTreeSource(twoSongs)).scanAll()
        val oneOnly = mapOf(
            "main" to listOf(dir("main/A", "A")),
            "main/A" to listOf(file("main/A/One.flac", "One.flac", size = 1_000)),
        )
        val report = db.scanner(FakeFileTreeSource(oneOnly)).scanAll(ScanMode.QUICK)

        assertThat(report.markedMissing).isEqualTo(1)
        assertThat(db.songDao().observeMissing().first().map { it.fileName }).containsExactly("Two.flac")
        val root = db.rootDao().getById(rootId)!!
        assertThat(root.availability).isEqualTo(RootAvailability.OK)
        assertThat(root.lastSeenAt).isNotNull()
    }

    @Test
    fun `a revoked root is skipped - nothing is marked missing and it lands in Access lost`() = runBlocking<Unit> {
        val rootId = mainRoot()
        db.scanner(FakeFileTreeSource(twoSongs)).scanAll()
        val seenAt = db.rootDao().getById(rootId)!!.lastSeenAt

        // Grant revoked: the tree would now list nothing, but the scan must never get that far.
        val access = FakeRootAccess(mapOf(rootId to RootAvailability.PERMISSION_LOST))
        val report = db.scanner(FakeFileTreeSource(emptyMap()), rootAccess = access).scanAll(ScanMode.QUICK)

        assertThat(report.skippedRoots).containsExactly(rootId, RootAvailability.PERMISSION_LOST)
        assertThat(report.markedMissing).isEqualTo(0)
        assertThat(db.songDao().observeMissing().first()).isEmpty()
        assertThat(db.songDao().getByRootForScan(rootId).none { it.missing }).isTrue()
        val root = db.rootDao().getById(rootId)!!
        assertThat(root.availability).isEqualTo(RootAvailability.PERMISSION_LOST)
        assertThat(root.lastSeenAt).isEqualTo(seenAt)

        // Access restored: the next scan enumerates and the root is OK again.
        access.byRootId = emptyMap()
        db.scanner(FakeFileTreeSource(twoSongs), rootAccess = access).scanAll(ScanMode.QUICK)
        assertThat(db.rootDao().getById(rootId)!!.availability).isEqualTo(RootAvailability.OK)
    }

    @Test
    fun `launch reconcile writes PERMISSION_LOST and UNMOUNTED and restores OK only for a readable tree`() = runBlocking<Unit> {
        val revoked = mainRoot("a", 0)
        val unplugged = mainRoot("b", 1)
        val lostEarlier = mainRoot("c", 2)
        val healthy = mainRoot("d", 3)
        val replugged = mainRoot("e", 4)
        val stillUnplugged = mainRoot("f", 5)
        db.rootDao().setAvailability(lostEarlier, RootAvailability.PERMISSION_LOST)
        db.rootDao().setAvailability(replugged, RootAvailability.UNMOUNTED)
        db.rootDao().setAvailability(stillUnplugged, RootAvailability.UNMOUNTED)
        val access = FakeRootAccess(
            mapOf(
                revoked to RootAvailability.PERMISSION_LOST,
                unplugged to RootAvailability.UNMOUNTED,
                stillUnplugged to RootAvailability.UNMOUNTED,
            ),
            // The tree of "f" answers, but its volume is not mounted: the check still fails.
            readable = setOf(replugged, stillUnplugged),
        )
        val scheduler = io.mockk.mockk<ScanScheduler>(relaxed = true)
        val triggers = LibraryScanTriggers(
            settings = fakeSettingsRepository(),
            rootDao = db.rootDao(),
            rootAccess = access,
            scheduler = scheduler,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            recovery = DefaultRootRecovery(db.rootDao(), access, scheduler),
        )

        triggers.reconcileAvailability()

        assertThat(db.rootDao().getById(revoked)!!.availability).isEqualTo(RootAvailability.PERMISSION_LOST)
        assertThat(db.rootDao().getById(unplugged)!!.availability).isEqualTo(RootAvailability.UNMOUNTED)
        // The check says OK but the tree-root query fails: no false OK.
        assertThat(db.rootDao().getById(lostEarlier)!!.availability).isEqualTo(RootAvailability.PERMISSION_LOST)
        assertThat(db.rootDao().getById(healthy)!!.availability).isEqualTo(RootAvailability.OK)
        // Check passes and the tree is readable: back to OK, and one QUICK scan reconciles it.
        assertThat(db.rootDao().getById(replugged)!!.availability).isEqualTo(RootAvailability.OK)
        assertThat(db.rootDao().getById(stillUnplugged)!!.availability).isEqualTo(RootAvailability.UNMOUNTED)
        // Probes run only for recorded non-OK roots whose check passes (no IPC for healthy roots).
        assertThat(access.probed).containsExactly(lostEarlier, replugged)
        io.mockk.verify(exactly = 1) { scheduler.scan(ScanMode.QUICK, ScanTrigger.BACKGROUND) }
    }

    @Test
    fun `recovery limited to some roots leaves the others alone and schedules nothing when none recover`() = runBlocking<Unit> {
        val a = mainRoot("a", 0)
        val b = mainRoot("b", 1)
        db.rootDao().setAvailability(a, RootAvailability.UNMOUNTED)
        db.rootDao().setAvailability(b, RootAvailability.UNMOUNTED)
        val access = FakeRootAccess(readable = setOf(a, b))
        val scheduler = io.mockk.mockk<ScanScheduler>(relaxed = true)
        val recovery = DefaultRootRecovery(db.rootDao(), access, scheduler)

        assertThat(recovery.recover(setOf(b))).containsExactly(b)
        assertThat(db.rootDao().getById(a)!!.availability).isEqualTo(RootAvailability.UNMOUNTED)
        assertThat(db.rootDao().getById(b)!!.availability).isEqualTo(RootAvailability.OK)

        access.readable = emptySet()
        assertThat(recovery.recover()).isEmpty()
        io.mockk.verify(exactly = 1) { scheduler.scan(ScanMode.QUICK, ScanTrigger.BACKGROUND) }
    }

    @Test
    fun `a volume mount runs recovery`() = runBlocking<Unit> {
        val a = mainRoot("a", 0)
        db.rootDao().setAvailability(a, RootAvailability.UNMOUNTED)
        val access = FakeRootAccess(readable = setOf(a))
        var onMounted: (() -> Unit)? = null
        val triggers = LibraryScanTriggers(
            settings = fakeSettingsRepository(),
            rootDao = db.rootDao(),
            rootAccess = access,
            scheduler = io.mockk.mockk(relaxed = true),
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            recovery = DefaultRootRecovery(db.rootDao(), access, io.mockk.mockk(relaxed = true)),
            volumeMounts = VolumeMountSource { onMounted = it },
        )
        triggers.onLaunch()
        // Launch reconcile recovers it (asynchronously); unmount again and replay a mount event.
        awaitAvailability(a, RootAvailability.OK)
        db.rootDao().setAvailability(a, RootAvailability.UNMOUNTED)
        onMounted!!.invoke()
        awaitAvailability(a, RootAvailability.OK)
    }

    private suspend fun awaitAvailability(rootId: Long, expected: RootAvailability) {
        kotlinx.coroutines.withTimeout(5_000) {
            while (db.rootDao().getById(rootId)!!.availability != expected) kotlinx.coroutines.delay(10)
        }
    }

    @Test
    fun `a failed tree query is an error, not an empty folder, and other roots still scan`() = runBlocking<Unit> {
        val brokenId = mainRoot("main", 0)
        val okId = mainRoot("other", 1)
        val tree = twoSongs + mapOf(
            "other" to listOf(file("other/Solo.flac", "Solo.flac", size = 5_000)),
        )
        db.scanner(FakeFileTreeSource(tree)).scanAll()

        // A null cursor deep inside "main" (folder A) — the whole root is skipped, untouched.
        val withNewFile = FakeFileTreeSource(
            tree + mapOf("other" to listOf(file("other/Solo.flac", "Solo.flac", size = 5_000), file("other/New.flac", "New.flac", size = 6_000))),
            failing = mapOf("main/A" to TreeQueryException.Kind.UNAVAILABLE),
        )
        val report = db.scanner(withNewFile).scanAll(ScanMode.QUICK)

        assertThat(report.skippedRoots).containsExactly(brokenId, RootAvailability.UNMOUNTED)
        assertThat(db.songDao().observeMissing().first()).isEmpty()
        assertThat(db.rootDao().getById(brokenId)!!.availability).isEqualTo(RootAvailability.UNMOUNTED)
        assertThat(db.songDao().getByRootForScan(okId).map { it.fileName }).containsExactly("Solo.flac", "New.flac")
    }

    @Test
    fun `zero children for a root that had content aborts reconciliation`() = runBlocking<Unit> {
        val rootId = mainRoot()
        db.scanner(FakeFileTreeSource(twoSongs)).scanAll()

        val report = db.scanner(FakeFileTreeSource(mapOf("main" to emptyList()))).scanAll(ScanMode.QUICK)

        assertThat(report.skippedRoots.keys).containsExactly(rootId)
        assertThat(db.songDao().observeMissing().first()).isEmpty()
    }

    @Test
    fun `a disabled root is not scanned and its songs are never marked missing`() = runBlocking<Unit> {
        val rootId = mainRoot()
        db.scanner(FakeFileTreeSource(twoSongs)).scanAll()
        db.rootDao().setEnabled(rootId, false)

        db.scanner(FakeFileTreeSource(emptyMap())).scanAll(ScanMode.QUICK)

        assertThat(db.songDao().getByRootForScan(rootId).none { it.missing }).isTrue()
    }

    // --- Move detection (R5-18) ---

    @Test
    fun `a moved file keeps its songId and user data`() = runBlocking<Unit> {
        mainRoot()
        val extractor = CountingTagExtractor(
            mapOf(
                "main/A/One.flac" to tags(title = "One", artist = "Band", durationMs = 200_000),
                "main/B/One (remaster).flac" to tags(title = "One", artist = "Band", durationMs = 200_300),
            ),
        )
        val before = mapOf(
            "main" to listOf(dir("main/A", "A")),
            "main/A" to listOf(file("main/A/One.flac", "One.flac", size = 7_777)),
        )
        db.scanner(FakeFileTreeSource(before), tagExtractor = extractor).scanAll()
        val original = db.songDao().observeAll().first().single()
        db.songDao().setFavorite(original.id, true)
        db.songDao().setRating(original.id, 8, 1_000L)

        val after = mapOf(
            "main" to listOf(dir("main/B", "B")),
            "main/B" to listOf(file("main/B/One (remaster).flac", "One (remaster).flac", size = 7_777)),
        )
        val report = db.scanner(FakeFileTreeSource(after), tagExtractor = extractor).scanAll(ScanMode.QUICK)

        assertThat(report.moved).isEqualTo(1)
        val moved = db.songDao().observeAll().first().single()
        assertThat(moved.id).isEqualTo(original.id)
        assertThat(moved.relPath).isEqualTo("B/One (remaster).flac")
        assertThat(moved.favorite).isTrue()
        assertThat(moved.rating).isEqualTo(8)
        assertThat(db.songDao().observeMissing().first()).isEmpty()
    }

    @Test
    fun `ambiguous move candidates are not paired and are listed for relinking`() = runBlocking<Unit> {
        mainRoot()
        val sameTags = tags(title = "Untitled", artist = "Band", durationMs = 100_000)
        val extractor = CountingTagExtractor(default = sameTags)
        val before = mapOf(
            "main" to listOf(dir("main/A", "A")),
            "main/A" to listOf(
                file("main/A/x1.flac", "x1.flac", size = 500),
                file("main/A/x2.flac", "x2.flac", size = 500),
            ),
        )
        db.scanner(FakeFileTreeSource(before), tagExtractor = extractor).scanAll()

        val after = mapOf(
            "main" to listOf(dir("main/B", "B")),
            "main/B" to listOf(file("main/B/y.flac", "y.flac", size = 500)),
        )
        val report = db.scanner(FakeFileTreeSource(after), tagExtractor = extractor).scanAll(ScanMode.QUICK)

        assertThat(report.moved).isEqualTo(0)
        assertThat(db.songDao().observeMissing().first().map { it.fileName }).containsExactly("x1.flac", "x2.flac")
        val relink = db.libraryHealthDao().getAll().filter { it.type == HealthIssueType.RELINK_CANDIDATE }
        assertThat(relink.map { it.relPath }).containsExactly("B/y.flac")
    }

    // --- Folder rows (folder-row-reconciliation) ---

    @Test
    fun `stale folder rows are pruned unless they hold songs or rules`() = runBlocking<Unit> {
        val rootId = mainRoot()
        val full = mapOf(
            "main" to listOf(dir("main/Keep", "Keep"), dir("main/Gone", "Gone"), dir("main/Moved", "Moved")),
            "main/Keep" to listOf(file("main/Keep/k.flac", "k.flac", size = 1)),
            "main/Gone" to listOf(file("main/Gone/g.flac", "g.flac", size = 2)),
            "main/Moved" to listOf(dir("main/Moved/Sub", "Sub")),
            "main/Moved/Sub" to listOf(file("main/Moved/Sub/m.flac", "m.flac", size = 3)),
        )
        db.scanner(FakeFileTreeSource(full)).scanAll()
        // Ghost rows for directories that are not on disk: one plain, one carrying a folder rule.
        db.folderDao().upsert(Folder(rootId = rootId, relPath = "Ghost"))
        db.folderDao().upsert(Folder(rootId = rootId, relPath = "Archived", flags = FolderFlag.EXCL_SHUFFLE.bit))
        // Moved/Sub's file moves to Keep (same size/tags): its old folders end up empty.
        val pruned = mapOf(
            "main" to listOf(dir("main/Keep", "Keep")),
            "main/Keep" to listOf(file("main/Keep/k.flac", "k.flac", size = 1), file("main/Keep/m.flac", "m.flac", size = 3)),
        )
        db.scanner(FakeFileTreeSource(pruned)).scanAll(ScanMode.QUICK)

        val paths = db.folderDao().getByRoot(rootId).map { it.relPath }
        // Gone keeps its row (its song is missing, Locate needs it); Archived keeps its rule;
        // Ghost and the emptied Moved/Moved/Sub (no songs, no rules, not on disk) are dropped.
        assertThat(paths).containsExactly("", "Keep", "Gone", "Archived")

        // Browse shows only folders with present songs.
        val visible = FolderTree.populated(db.folderDao().getByRoot(rootId), db.songDao().observeAll().first())
        assertThat(visible.map { it.relPath }).containsExactly("", "Keep")
    }

    // --- Scanner rules on every root type (scanner-rules-coverage) ---

    @Test
    fun `a root-level nomedia excludes the whole tree`() = runBlocking<Unit> {
        mainRoot()
        val tree = mapOf(
            "main" to listOf(file("main/.nomedia", ".nomedia", size = 0), dir("main/A", "A")),
            "main/A" to listOf(file("main/A/One.flac", "One.flac")),
        )
        val source = FakeFileTreeSource(tree)
        db.scanner(source).scanAll()
        assertThat(db.songDao().observeAll().first()).isEmpty()
        // The excluded subtree is never even listed.
        assertThat(source.listCalls).isEqualTo(1)
    }

    @Test
    fun `path globs, directory globs and dot-directories are applied`() = runBlocking<Unit> {
        mainRoot()
        val tree = mapOf(
            "main" to listOf(dir("main/Live", "Live"), dir("main/Studio", "Studio"), dir("main/.trackforge", ".trackforge")),
            "main/Live" to listOf(file("main/Live/l.flac", "l.flac")),
            "main/Studio" to listOf(
                file("main/Studio/keep.flac", "keep.flac"),
                file("main/Studio/demo-1.flac", "demo-1.flac"),
                dir("main/Studio/Bonus", "Bonus"),
            ),
            "main/Studio/Bonus" to listOf(file("main/Studio/Bonus/b.flac", "b.flac")),
            "main/.trackforge" to listOf(file("main/.trackforge/x.flac", "x.flac")),
        )
        val settings = fakeSettingsRepository(ignorePatterns = listOf("Live/", "**/demo*", "Studio/Bonus"))

        db.scanner(FakeFileTreeSource(tree), settings = settings).scanAll()

        assertThat(db.songDao().observeAll().first().map { it.relPath }).containsExactly("Studio/keep.flac")
    }

    @Test
    fun `nomedia and minimum duration apply to instrumental roots too`() = runBlocking<Unit> {
        mainRoot()
        db.rootDao().upsert(Root(type = RootType.INSTRUMENTAL, treeUri = "inst", sortOrder = 1))
        val tree = mapOf(
            "main" to listOf(file("main/Long.flac", "Long.flac"), file("main/Hidden.flac", "Hidden.flac")),
            "inst" to listOf(
                file("inst/Long (Instrumental).flac", "Long (Instrumental).flac"),
                dir("inst/Private", "Private"),
            ),
            "inst/Private" to listOf(
                file("inst/Private/.nomedia", ".nomedia"),
                file("inst/Private/Hidden (Instrumental).flac", "Hidden (Instrumental).flac"),
            ),
        )
        val shortInst = CountingTagExtractor(
            mapOf("inst/Long (Instrumental).flac" to tags(durationMs = 5_000)),
            default = tags(durationMs = 200_000),
        )
        val settings = fakeSettingsRepository(minimumDurationFilterEnabled = true, minimumDurationSeconds = 30)

        db.scanner(FakeFileTreeSource(tree), tagExtractor = shortInst, settings = settings).scanAll()

        val songs = db.songDao().observeAll().first()
        assertThat(songs.map { it.fileName }).containsExactly("Long.flac", "Hidden.flac")
        assertThat(songs.flatMap { db.variantDao().getBySong(it.id) }).isEmpty()
        // The .nomedia folder is not even flagged as an orphan: it is invisible to the scan.
        assertThat(db.libraryHealthDao().getAll().filter { it.type == HealthIssueType.ORPHAN_INSTRUMENTAL }).isEmpty()
    }

    // --- Performance budget (scanner-performance-budget) ---

    @Test
    fun `scan cost is batched - no per-file identity, docUri or normKey lookups`() = runBlocking<Unit> {
        mainRoot()
        val files = 600
        val tree = mutableMapOf<String, List<FileTreeEntry>>()
        tree["main"] = (0 until 20).map { dir("main/D$it", "D$it") }
        for (d in 0 until 20) {
            tree["main/D$d"] = (0 until files / 20).map { i -> file("main/D$d/T$i.flac", "T$i.flac", size = (d * 1000 + i).toLong()) }
        }
        val counting = CountingSongDao(db.songDao())
        var transactions = 0
        val runner = object : ScanTransactionRunner {
            override suspend fun <T> run(block: suspend () -> T): T {
                transactions++
                return block()
            }
        }

        val started = System.nanoTime()
        db.scanner(FakeFileTreeSource(tree), songDao = counting, transactions = runner).scanAll(ScanMode.QUICK)
        val firstScanMs = (System.nanoTime() - started) / 1_000_000

        assertThat(db.songDao().observeAll().first()).hasSize(files)
        assertThat(counting.perFileLookups).isEqualTo(0)
        assertThat(counting.upserts).isEqualTo(files)
        // One transaction per folder, never one per file.
        assertThat(transactions).isEqualTo(20)

        counting.reset()
        val again = System.nanoTime()
        db.scanner(FakeFileTreeSource(tree), songDao = counting).scanAll(ScanMode.QUICK)
        val quickMs = (System.nanoTime() - again) / 1_000_000
        assertThat(counting.perFileLookups).isEqualTo(0)
        assertThat(counting.upserts).isEqualTo(0)
        println("scanner budget: $files files, first scan ${firstScanMs}ms, quick rescan ${quickMs}ms")
    }

    /** Counts the per-row lookups the §5 budget forbids inside the per-file loop. */
    private class CountingSongDao(private val delegate: SongDao) : SongDao by delegate {
        var perFileLookups = 0
        var upserts = 0

        fun reset() {
            perFileLookups = 0
            upserts = 0
        }

        override suspend fun findByIdentity(rootId: Long, relPath: String, cueTrackNo: Int) =
            delegate.findByIdentity(rootId, relPath, cueTrackNo).also { perFileLookups++ }

        override suspend fun findByDocUri(docUri: String) = delegate.findByDocUri(docUri).also { perFileLookups++ }

        override suspend fun findByNormKey(normKey: String) = delegate.findByNormKey(normKey).also { perFileLookups++ }

        override suspend fun upsert(song: dev.trackforge.player.core.model.Song): Long {
            upserts++
            return delegate.upsert(song)
        }
    }
}
