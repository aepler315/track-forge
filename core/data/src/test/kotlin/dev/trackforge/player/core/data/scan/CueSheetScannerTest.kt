package dev.trackforge.player.core.data.scan

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** §5 cue support (sidecar): child rows, BOM, multi-FILE, hidden-source stability, normKey. */
@RunWith(RobolectricTestRunner::class)
class CueSheetScannerTest {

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

    private val cueText = """
        PERFORMER "Artist"
        TITLE "Album"
        FILE "Album.flac" WAVE
          TRACK 01 AUDIO
            TITLE "Intro"
            INDEX 01 00:00:00
          TRACK 02 AUDIO
            TITLE "Main"
            INDEX 01 01:00:00
    """.trimIndent()

    private fun treeWith(cueBytes: ByteArray) = FakeFileTreeSource(
        mapOf(
            "tree://main" to listOf(
                file("doc://Album.flac", "Album.flac"),
                file("doc://Album.cue", "Album.cue"),
            ),
        ),
        contents = mapOf("doc://Album.cue" to cueBytes),
    )

    private val albumTags = CountingTagExtractor(default = tags(title = "Album", artist = "Artist", durationMs = 180_000))

    @Test
    fun `sidecar cue creates child tracks and hides the source file`() = runBlocking<Unit> {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "tree://main"))

        db.scanner(treeWith(cueText.toByteArray()), tagExtractor = albumTags).scanAll()

        val visible = db.songDao().observeAll().first()
        val children = visible.filter { it.isCueChild }.sortedBy { it.cueTrackNo }
        assertThat(children.map { it.title }).containsExactly("Intro", "Main").inOrder()
        assertThat(children[0].cueStartMs).isEqualTo(0L)
        assertThat(children[0].cueEndMs).isEqualTo(60_000L)
        assertThat(children[1].cueStartMs).isEqualTo(60_000L)
        assertThat(children[1].cueEndMs).isEqualTo(180_000L)
        // R5-36: child normKey = source normKey + #NN.
        assertThat(children.map { it.normKey }).containsExactly("album#01", "album#02").inOrder()
        // The source is hidden from browse but still a row.
        assertThat(visible.none { it.fileName == "Album.flac" && !it.isCueChild }).isTrue()
        val source = db.songDao().findByIdentity(1, "Album.flac", 0)!!
        assertThat(source.isCueSource).isTrue()
    }

    @Test
    fun `a UTF-8 BOM before the first command is ignored`() = runBlocking<Unit> {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "tree://main"))
        val withBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + cueText.toByteArray()

        db.scanner(treeWith(withBom), tagExtractor = albumTags).scanAll()

        val children = db.songDao().observeAll().first().filter { it.isCueChild }
        assertThat(children.map { it.album }.distinct()).containsExactly("Album")
        assertThat(children).hasSize(2)
    }

    @Test
    fun `a multi-FILE sheet goes to Health as a broken cue and leaves the source visible`() = runBlocking<Unit> {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "tree://main"))
        val multi = """
            FILE "Album.flac" WAVE
              TRACK 01 AUDIO
                INDEX 01 00:00:00
            FILE "Album2.flac" WAVE
              TRACK 02 AUDIO
                INDEX 01 00:00:00
        """.trimIndent()

        db.scanner(treeWith(multi.toByteArray()), tagExtractor = albumTags).scanAll()

        val visible = db.songDao().observeAll().first()
        assertThat(visible.map { it.fileName }).containsExactly("Album.flac")
        assertThat(visible.single().isCueChild).isFalse()
        val issues = db.libraryHealthDao().getAll()
        assertThat(issues.map { it.type }).containsExactly(HealthIssueType.BROKEN_CUE)
    }

    @Test
    fun `a rescan never unhides the cue source between its rebuild and the cue pass`() = runBlocking<Unit> {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "tree://main"))
        val tree = treeWith(cueText.toByteArray())
        db.scanner(tree, tagExtractor = albumTags).scanAll()

        // Observe the stored source after every committed folder/cue transaction of a FULL rescan.
        val observed = mutableListOf<Boolean>()
        val probe = object : ScanTransactionRunner {
            override suspend fun <T> run(block: suspend () -> T): T {
                val result = block()
                db.songDao().findByIdentity(1, "Album.flac", 0)?.let { observed += it.isCueSource }
                return result
            }
        }
        db.scanner(tree, tagExtractor = albumTags, transactions = probe).scanAll(ScanMode.FULL)

        assertThat(observed).isNotEmpty()
        assertThat(observed).doesNotContain(false)
    }

    @Test
    fun `a source whose cue sheet disappears becomes a plain song and its children go missing`() = runBlocking<Unit> {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "tree://main"))
        db.scanner(treeWith(cueText.toByteArray()), tagExtractor = albumTags).scanAll()

        val withoutCue = FakeFileTreeSource(mapOf("tree://main" to listOf(file("doc://Album.flac", "Album.flac"))))
        db.scanner(withoutCue, tagExtractor = albumTags).scanAll(ScanMode.QUICK)

        val visible = db.songDao().observeAll().first()
        assertThat(visible.map { it.fileName to it.isCueChild }).containsExactly("Album.flac" to false)
        assertThat(db.songDao().observeMissing().first().map { it.cueTrackNo }).containsExactly(1, 2)
    }
}
