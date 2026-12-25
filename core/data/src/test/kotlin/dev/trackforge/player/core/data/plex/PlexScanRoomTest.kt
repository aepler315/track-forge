package dev.trackforge.player.core.data.plex

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.art.EmbeddedArt
import dev.trackforge.player.core.data.art.SongArt
import dev.trackforge.player.core.data.browse.SongDelete
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.data.scan.CountingTagExtractor
import dev.trackforge.player.core.data.scan.ExtractedTags
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.data.scan.RootAccess
import dev.trackforge.player.core.data.scan.ScanMode
import dev.trackforge.player.core.data.scan.TagExtractor
import dev.trackforge.player.core.data.scan.scanner
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.RootType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * BN-460: the Artists, Instrumentals and Stems folders of one Plex library on a Windows PC scan
 * into songs, instrumentals and stem sets with the unchanged §5/§6 scanner.
 */
@RunWith(RobolectricTestRunner::class)
class PlexScanRoomTest {
    private lateinit var db: AppDatabase
    private lateinit var dir: File
    private lateinit var fx: PlexFixture
    private val song = "D:\\Music\\Artists\\Muse\\Absolution\\01 Intro.flac"
    private val plex = FakePlex(
        listOf(
            song,
            "D:\\Music\\Artists\\Muse\\Absolution\\02 Hysteria.flac",
            "D:\\Music\\Instrumentals\\Muse\\Absolution\\02 Hysteria (Instrumental).flac",
            "D:\\Music\\Stems\\Muse\\Absolution\\02 Hysteria\\drums.flac",
            "D:\\Music\\Stems\\Muse\\Absolution\\02 Hysteria\\bass.flac",
        ),
    )
    private val noLocal = object : FileTreeSource {
        override suspend fun listChildren(treeUri: String): List<FileTreeEntry> = error("SAF asked for a Plex URI")
    }

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        dir = File(context.cacheDir, "plex-test").apply { deleteRecursively() }
        fx = PlexFixture(plex, dir)
        fx.signIn()
        for ((name, type) in listOf("Artists" to RootType.MAIN, "Instrumentals" to RootType.INSTRUMENTAL, "Stems" to RootType.STEMS)) {
            db.rootDao().upsert(MusicRoots.append(db.rootDao().getAll(), FakePlex.tree("D:\\Music\\$name"), type))
        }
    }

    @After
    fun tearDown() {
        db.close()
        dir.deleteRecursively()
    }

    private fun scanner(tags: TagExtractor = CountingTagExtractor()) = db.scanner(
        tree = RoutingFileTreeSource(noLocal, fx.library),
        tagExtractor = RoutingTagExtractor(tags, fx.library),
        rootAccess = RoutingRootAccess(RootAccess.AlwaysAvailable, fx.sessions, fx.library),
    )

    private suspend fun songs() = db.songDao().getByRootForScan(1)

    @Test
    fun `three folders become songs, an instrumental and a stem set`() = runBlocking<Unit> {
        scanner().scanAll(ScanMode.QUICK)
        val hysteria = songs().single { it.relPath == "Muse/Absolution/02 Hysteria.flac" }
        assertThat(songs()).hasSize(2)
        assertThat(db.variantDao().getAll().single().songId).isEqualTo(hysteria.id)
        val set = db.stemSetDao().getAll().single()
        assertThat(set.songId).isEqualTo(hysteria.id)
        assertThat(db.stemDao().getByStemSet(set.id).map { it.rawName }).containsExactly("drums", "bass")
        assertThat(db.libraryHealthDao().getAll()).isEmpty()
        assertThat(SongDelete.canDeleteFile(hysteria)).isFalse()

        // The stored docUri opens after a restart without asking the server.
        val asked = plex.requests.size
        val restarted = PlexLibrary(fx.client) { dir }
        assertThat(restarted.part(hysteria.docUri)!!.key).isEqualTo("/library/parts/1/1700000000/file.flac")
        assertThat(plex.requests.size).isEqualTo(asked)
    }

    @Test
    fun `a second quick scan reads no tags, a changed file is read again`() = runBlocking<Unit> {
        scanner().scanAll(ScanMode.QUICK)
        assertThat(scanner().scanAll(ScanMode.QUICK).tagReads).isEqualTo(0)
        plex.tracks = plex.tracks.map { if (it.file == song) it.copy(stamp = it.stamp + 60) else it }
        assertThat(scanner().scanAll(ScanMode.QUICK).tagReads).isEqualTo(1)
    }

    @Test
    fun `the PC being off marks nothing missing`() = runBlocking<Unit> {
        scanner().scanAll(ScanMode.QUICK)
        plex.serverUp = false
        val report = scanner().scanAll(ScanMode.QUICK)
        assertThat(report.skippedRoots.keys).containsExactly(1L, 2L, 3L)
        assertThat(songs().none { it.missing }).isTrue()
        assertThat(db.rootDao().getAll().map { it.availability }.toSet()).containsExactly(RootAvailability.UNMOUNTED)
        plex.serverUp = true
        fx.now += 60_000
        scanner().scanAll(ScanMode.QUICK)
        assertThat(db.rootDao().getAll().map { it.availability }.toSet()).containsExactly(RootAvailability.OK)
    }

    @Test
    fun `signed out is access lost, and a file gone from the PC is missing`() = runBlocking<Unit> {
        scanner().scanAll(ScanMode.QUICK)
        plex.tracks = plex.tracks.filterNot { it.file == song }
        scanner().scanAll(ScanMode.QUICK)
        assertThat(songs().filter { it.missing }.map { it.relPath }).containsExactly("Muse/Absolution/01 Intro.flac")
        fx.client.signOut()
        scanner().scanAll(ScanMode.QUICK)
        assertThat(db.rootDao().getById(1)!!.availability).isEqualTo(RootAvailability.PERMISSION_LOST)
    }

    /** A reader whose file reads fail, as the provider reports them. */
    private inner class FailingReader(val serverGoesDown: Boolean) : TagExtractor {
        override suspend fun extract(docUri: String): ExtractedTags? {
            if (serverGoesDown) plex.serverUp = false
            fx.library.readFailures.incrementAndGet()
            return null
        }
    }

    @Test
    fun `the server vanishing mid-scan stores no untagged rows`() = runBlocking<Unit> {
        scanner(FailingReader(serverGoesDown = true)).scanAll(ScanMode.QUICK)
        assertThat(songs()).isEmpty()
    }

    @Test
    fun `an unreadable file gets Plex's own metadata`() = runBlocking<Unit> {
        scanner(FailingReader(serverGoesDown = false)).scanAll(ScanMode.QUICK)
        val intro = songs().single { it.relPath == "Muse/Absolution/01 Intro.flac" }
        assertThat(intro.title).isEqualTo("Plex title 0")
        assertThat(intro.artist).isEqualTo("Plex artist")
        assertThat(intro.durationMs).isEqualTo(60_500)
    }

    /** Calls [onRead] before each tag read of a main file. */
    private inner class WatchingReader(val onRead: suspend () -> Unit) : TagExtractor {
        private val inner = CountingTagExtractor()
        val read = mutableListOf<String>()
        override suspend fun extract(docUri: String): ExtractedTags? {
            read += PlexUris.parse(docUri)!!.path
            onRead()
            return inner.extract(docUri)
        }
    }

    @Test
    fun `instrumentals and stems are matched from the listing, before slow main reads`() = runBlocking<Unit> {
        // The state an interrupted first scan leaves: songs are there, their variants are not.
        scanner().scanAll(ScanMode.QUICK)
        listOf("variants", "stems", "stem_sets").forEach { db.openHelper.writableDatabase.execSQL("DELETE FROM $it") }
        plex.tracks = plex.tracks.map { if (it.file == song) it.copy(stamp = it.stamp + 60) else it }

        val seen = mutableListOf<Pair<Int, Int>>()
        val reader = WatchingReader { seen += db.variantDao().getAll().size to db.stemSetDao().getAll().size }
        scanner(reader).scanAll(ScanMode.QUICK)
        assertThat(seen).containsExactly(1 to 1)
        // Only the changed main file was opened, no stem and no instrumental.
        assertThat(reader.read).containsExactly("D:/Music/Artists/Muse/Absolution/01 Intro.flac")
        assertThat(db.variantDao().getAll().single().durationMs).isEqualTo(60_500)
        assertThat(db.libraryHealthDao().getAll()).isEmpty()
    }

    @Test
    fun `differently named instrumentals and stems still find their song`() = runBlocking<Unit> {
        plex.tracks = plex.tracks.filter { "Artists" in it.file } + listOf(
            "D:\\Music\\Instrumentals\\Muse\\Hysteria [Instrumental].flac",
            "D:\\Music\\Instrumentals\\Muse\\Absolution\\Unknown Song.flac",
            "D:\\Music\\Stems\\Muse\\Absolution\\Hysteria\\drums.flac",
            "D:\\Music\\Stems\\Muse\\Absolution\\Hysteria\\bass.flac",
        ).map { FakePlex.Track(it, it.toByteArray()) }
        repeat(2) { // the second scan keeps the match
            scanner().scanAll(ScanMode.QUICK)
            val hysteria = songs().single { it.relPath == "Muse/Absolution/02 Hysteria.flac" }
            assertThat(db.variantDao().getAll().single().songId).isEqualTo(hysteria.id)
            assertThat(db.stemSetDao().getAll().single().songId).isEqualTo(hysteria.id)
            assertThat(db.libraryHealthDao().getAll().map { it.relPath }).containsExactly("Muse/Absolution/Unknown Song.flac")
        }
    }

    @Test
    fun `an exact match beats a similar name in the same folder`() = runBlocking<Unit> {
        val similar = "D:\\Music\\Instrumentals\\Muse\\Absolution\\Hysteria - Instrumental.flac"
        plex.tracks = plex.tracks + FakePlex.Track(similar, similar.toByteArray())
        scanner().scanAll(ScanMode.QUICK)
        assertThat(db.variantDao().getAll().single().relPath).isEqualTo("Muse/Absolution/02 Hysteria (Instrumental).flac")
        assertThat(db.libraryHealthDao().getAll().map { it.relPath }).containsExactly("Muse/Absolution/Hysteria - Instrumental.flac")
    }

    @Test
    fun `the cover comes from the server, with the token in a header only`() = runBlocking<Unit> {
        scanner().scanAll(ScanMode.QUICK)
        val hysteria = songs().single { it.relPath == "Muse/Absolution/02 Hysteria.flac" }
        assertThat(fx.library.cover(hysteria.docUri)!!.decodeToString()).isEqualTo("cover 1")
        assertThat(plex.requests.last().url).doesNotContain(plex.serverToken)
        assertThat(SongArt.model(hysteria)).isEqualTo(EmbeddedArt(hysteria.docUri, hysteria.fileMtime))
    }

    @Test
    fun `folders inside a library folder are offered for picking`() = runBlocking<Unit> {
        assertThat(fx.library.subfolders(FakePlex.ID, "3", "D:\\Music"))
            .containsExactly("D:/Music/Artists", "D:/Music/Instrumentals", "D:/Music/Stems")
    }
}
