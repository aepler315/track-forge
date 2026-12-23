package dev.trackforge.player.core.data.lyrics

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.scan.FakeFileTreeSource
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.NullTagExtractor
import dev.trackforge.player.core.data.scan.TagExtractor
import dev.trackforge.player.core.data.scan.file
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Lyrics
import dev.trackforge.player.core.model.LyricsSource
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.DefaultSettingsRepository
import dev.trackforge.player.core.settings.SettingsKeys
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LyricsRepositoryRoomIntegrationTest {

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
    fun `sidecar lrc is resolved when there is no embedded lyric`() = runBlocking {
        val tree = mapOf(
            "main" to listOf(
                file("main/Song.flac", "Song.flac"),
                file("main/Song.lrc", "Song.lrc"),
            ),
        )
        val contents = mapOf("main/Song.lrc" to "[00:01.00]Hello".toByteArray())
        val songId = db.songDao().upsert(sample(docUri = "main/Song.flac"))
        val repo = repo(tree, contents)
        val got = repo.resolve(db.songDao().getById(songId)!!)
        assertThat(got!!.source).isEqualTo(LyricsSource.LRC)
        assertThat(got.synced).isTrue()
        assertThat(got.body).contains("Hello")
        Unit
    }

    /** BN-106 / R21.1-10: tag parsing and SAF reads never run on the caller's (main) thread. */
    @Test
    fun `resolve reads tags and sidecars on the io dispatcher, not the caller thread`() = runBlocking {
        val tree = mapOf("main" to listOf(file("main/Song.flac", "Song.flac")))
        var extractorThread = ""
        val extractor = object : TagExtractor {
            override suspend fun extract(docUri: String) =
                NullTagExtractor().extract(docUri).also { extractorThread = Thread.currentThread().name }
        }
        val io = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "lyrics-io-test") }
        try {
            val repo = repo(tree, extractor = extractor).apply {
                ioDispatcher = io.asCoroutineDispatcher()
            }
            val songId = db.songDao().upsert(sample(docUri = "main/Song.flac"))
            repo.resolve(db.songDao().getById(songId)!!)
            // Debug coroutine names append " @coroutine#N".
            assertThat(extractorThread).startsWith("lyrics-io-test")
        } finally {
            io.shutdown()
        }
        Unit
    }

    @Test
    fun `embedded lyrics beat a sidecar`() = runBlocking {
        val tree = mapOf(
            "main" to listOf(
                file("main/Song.flac", "Song.flac"),
                file("main/Song.lrc", "Song.lrc"),
            ),
        )
        val contents = mapOf("main/Song.lrc" to "[00:01.00]Sidecar".toByteArray())
        val extractor = object : TagExtractor {
            override suspend fun extract(docUri: String) =
                NullTagExtractor().extract(docUri)!!.copy(lyrics = "[00:02.00]Embedded")
        }
        val songId = db.songDao().upsert(sample(docUri = "main/Song.flac"))
        val repo = repo(tree, contents, extractor)
        val got = repo.resolve(db.songDao().getById(songId)!!)
        assertThat(got!!.source).isEqualTo(LyricsSource.EMBEDDED)
        assertThat(got.body).contains("Embedded")
        Unit
    }

    @Test
    fun `fetch stores online lyrics and writes a sidecar`() = runBlocking {
        val tree = mapOf("main" to listOf(file("main/Song.flac", "Song.flac")))
        val fileTree = FakeFileTreeSource(tree)
        val songId = db.songDao().upsert(sample(title = "The Black", artist = "Asking Alexandria"))
        val client = LrclibClient { _, _, _ -> "[00:01.00]Online" to true }
        val repo = DefaultLyricsRepository(
            lyricsDao = db.lyricsDao(),
            fileTree = fileTree,
            tagExtractor = NullTagExtractor(),
            settings = DefaultSettingsRepository(db.settingsDao()),
            lrclib = client,
        )
        val got = repo.fetch(db.songDao().getById(songId)!!)
        assertThat(got!!.source).isEqualTo(LyricsSource.ONLINE)
        assertThat(fileTree.readBytes("main/Song.lrc")!!.toString(Charsets.UTF_8)).contains("Online")
        Unit
    }

    @Test
    fun `resolve does not auto-fetch when the setting is off`() = runBlocking {
        val tree = mapOf("main" to listOf(file("main/Song.flac", "Song.flac")))
        var called = false
        val songId = db.songDao().upsert(sample(title = "The Black"))
        val repo = DefaultLyricsRepository(
            db.lyricsDao(),
            FakeFileTreeSource(tree),
            NullTagExtractor(),
            DefaultSettingsRepository(db.settingsDao()),
            LrclibClient { _, _, _ ->
                called = true
                "Online" to true
            },
        )
        val got = repo.resolve(db.songDao().getById(songId)!!)
        assertThat(got).isNull()
        assertThat(called).isFalse()
        Unit
    }

    @Test
    fun `auto-fetch runs when nothing local and the setting is on`() = runBlocking {
        val tree = mapOf("main" to listOf(file("main/Song.flac", "Song.flac")))
        val settings = DefaultSettingsRepository(db.settingsDao())
        settings.setValue(SettingsKeys.AUTO_FETCH_LYRICS, "true")
        val songId = db.songDao().upsert(sample(title = "The Black"))
        val repo = DefaultLyricsRepository(
            db.lyricsDao(),
            FakeFileTreeSource(tree),
            NullTagExtractor(),
            settings,
            LrclibClient { _, _, _ -> "[00:01.00]Online" to true },
        )
        val got = repo.resolve(db.songDao().getById(songId)!!)
        assertThat(got!!.source).isEqualTo(LyricsSource.ONLINE)
        assertThat(got.body).contains("Online")
        Unit
    }

    @Test
    fun `fetch skips sidecar when the setting is off`() = runBlocking {
        val tree = mapOf("main" to listOf(file("main/Song.flac", "Song.flac")))
        val fileTree = FakeFileTreeSource(tree)
        val settings = DefaultSettingsRepository(db.settingsDao())
        settings.setValue(SettingsKeys.SAVE_LRC_SIDECAR, "false")
        val songId = db.songDao().upsert(sample(title = "T"))
        val repo = DefaultLyricsRepository(
            db.lyricsDao(), fileTree, NullTagExtractor(), settings,
            LrclibClient { _, _, _ -> "Plain" to false },
        )
        repo.fetch(db.songDao().getById(songId)!!)
        assertThat(fileTree.readBytes("main/Song.lrc")).isNull()
        assertThat(repo.observe(songId).first().lyrics!!.source).isEqualTo(LyricsSource.ONLINE)
        Unit
    }

    /** §4: one row per source. An explicit fetch is still what the user sees afterwards, as before v13. */
    @Test
    fun `a fetch over embedded lyrics is shown, keeps the embedded row, and owns the offset`() = runBlocking<Unit> {
        val songId = db.songDao().upsert(sample(title = "T"))
        db.lyricsDao().upsert(Lyrics(songId, LyricsSource.EMBEDDED, synced = false, body = "Embedded", offsetMs = 9))
        val repo = DefaultLyricsRepository(
            db.lyricsDao(), FakeFileTreeSource(mapOf("main" to listOf(file("main/Song.flac", "Song.flac")))),
            NullTagExtractor(), DefaultSettingsRepository(db.settingsDao()), LrclibClient { _, _, _ -> "Online" to false },
        )
        repo.fetch(db.songDao().getById(songId)!!)
        assertThat(repo.observe(songId).first().lyrics!!.body).isEqualTo("Online")
        repo.setOffset(songId, 300)
        assertThat(db.lyricsDao().getAll(songId).associate { it.source to it.offsetMs })
            .containsExactly(LyricsSource.ONLINE, 300L, LyricsSource.EMBEDDED, 9L)
    }

    private fun sample(
        docUri: String = "main/Song.flac",
        title: String? = "Song",
        artist: String? = null,
    ) = Song(
        folderId = 0,
        normKey = "n",
        fileName = "Song.flac",
        docUri = docUri,
        title = title,
        artist = artist,
        albumArtist = artist,
        album = null,
    )

    private fun repo(
        tree: Map<String, List<FileTreeEntry>>,
        contents: Map<String, ByteArray> = emptyMap(),
        extractor: TagExtractor = NullTagExtractor(),
    ) = DefaultLyricsRepository(
        lyricsDao = db.lyricsDao(),
        fileTree = FakeFileTreeSource(tree, contents),
        tagExtractor = extractor,
        settings = DefaultSettingsRepository(db.settingsDao()),
        lrclib = LrclibClient { _, _, _ -> null },
    )

    private fun LrclibClient(block: suspend (String?, String?, String?) -> Pair<String, Boolean>?): LrclibClient =
        object : LrclibClient {
            override suspend fun fetch(artist: String?, title: String?, album: String?) = block(artist, title, album)
        }
}
