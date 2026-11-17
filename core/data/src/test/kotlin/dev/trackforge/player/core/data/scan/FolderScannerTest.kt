package dev.trackforge.player.core.data.scan

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.waveform.DefaultWaveformPregenerator
import dev.trackforge.player.core.data.waveform.WaveformRepository
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.VariantType
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Exercises the full §5/§6 scanner wiring (tree walk, normKey matching, stem canonicalization,
 * tag-mask derivation) against a real in-memory Room database.
 */
@RunWith(RobolectricTestRunner::class)
class FolderScannerTest {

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

    private val tree = mapOf(
        "main" to listOf(dir("main/Avenged Sevenfold", "Avenged Sevenfold")),
        "main/Avenged Sevenfold" to listOf(dir("main/Avenged Sevenfold/City Of Evil", "City Of Evil")),
        "main/Avenged Sevenfold/City Of Evil" to listOf(
            file("main/Avenged Sevenfold/City Of Evil/04 Bat Country.flac", "04 Bat Country.flac"),
        ),
        "inst" to listOf(dir("inst/Avenged Sevenfold (Instrumental)", "Avenged Sevenfold (Instrumental)")),
        "inst/Avenged Sevenfold (Instrumental)" to listOf(
            dir("inst/Avenged Sevenfold (Instrumental)/City Of Evil (Instrumental)", "City Of Evil (Instrumental)"),
        ),
        "inst/Avenged Sevenfold (Instrumental)/City Of Evil (Instrumental)" to listOf(
            file(
                "inst/Avenged Sevenfold (Instrumental)/City Of Evil (Instrumental)/04 Bat Country (Instrumental).flac",
                "04 Bat Country (Instrumental).flac",
            ),
        ),
        "stems" to listOf(dir("stems/Avenged Sevenfold (Stems)", "Avenged Sevenfold (Stems)")),
        "stems/Avenged Sevenfold (Stems)" to listOf(
            dir("stems/Avenged Sevenfold (Stems)/City Of Evil (Stems)", "City Of Evil (Stems)"),
        ),
        "stems/Avenged Sevenfold (Stems)/City Of Evil (Stems)" to listOf(
            dir(
                "stems/Avenged Sevenfold (Stems)/City Of Evil (Stems)/04 Bat Country (Stems)",
                "04 Bat Country (Stems)",
            ),
        ),
        "stems/Avenged Sevenfold (Stems)/City Of Evil (Stems)/04 Bat Country (Stems)" to listOf(
            file("stems/.../04 Bat Country (Stems)/04 Bat Country (Bass).flac", "04 Bat Country (Bass).flac"),
            file("stems/.../04 Bat Country (Stems)/04 Bat Country (Drums).flac", "04 Bat Country (Drums).flac"),
        ),
    )

    @Test
    fun `scanAll matches the Bat Country instrumental and stems to the main song`() = runBlocking<Unit> {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main", sortOrder = 0))
        db.rootDao().upsert(Root(type = RootType.INSTRUMENTAL, treeUri = "inst", sortOrder = 1))
        db.rootDao().upsert(Root(type = RootType.STEMS, treeUri = "stems", sortOrder = 2))
        db.stemRegistryDao().upsertAll(
            listOf(StemRegistryEntry("Bass", "bass", 0, 0), StemRegistryEntry("Drums", "drum", 0, 1)),
        )

        db.scanner(FakeFileTreeSource(tree)).scanAll()

        val song = db.songDao().observeAll().first().single()
        assertThat(song.normKey).isEqualTo("avenged sevenfold/city of evil/04 bat country")
        val variant = db.variantDao().getBySong(song.id).single()
        assertThat(variant.type).isEqualTo(VariantType.INSTRUMENTAL)
        val set = db.stemSetDao().getBySong(song.id)!!
        assertThat(db.stemDao().getByStemSet(set.id).map { it.canonicalName }).containsExactly("Bass", "Drums")
    }

    @Test
    fun `tag-masked fields are derived from the folder path instead of the untrusted embedded tag`() = runBlocking<Unit> {
        val rootId = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main"))
        val artistId = db.folderDao().upsert(Folder(rootId = rootId, relPath = "Artist"))
        db.folderDao().upsert(
            Folder(
                rootId = rootId,
                relPath = "Artist/Album (1999)",
                parentId = artistId,
                disabledTagFields = setOf(
                    TagMaskField.TITLE,
                    TagMaskField.ARTIST,
                    TagMaskField.ALBUM,
                    TagMaskField.TRACK,
                    TagMaskField.YEAR,
                    TagMaskField.GENRE,
                ),
            ),
        )
        val maskedTree = mapOf(
            "main" to listOf(dir("main/Artist", "Artist")),
            "main/Artist" to listOf(dir("main/Artist/Album (1999)", "Album (1999)")),
            "main/Artist/Album (1999)" to listOf(file("main/Artist/Album (1999)/04 Song.flac", "04 Song.flac")),
        )
        val bogus = ExtractedTags(
            title = "WRONG TITLE",
            artist = "WRONG ARTIST",
            albumArtist = "WRONG ALBUM ARTIST",
            album = "WRONG ALBUM",
            trackNo = 99,
            trackTotal = 12,
            discNo = 1,
            year = 1800,
            genre = "WRONG GENRE",
            composer = "Real Composer",
            comment = "Real Comment",
            durationMs = 200_000,
            codec = "FLAC",
            sampleRate = 44_100,
            bitrate = 900,
            channels = 2,
        )

        db.scanner(FakeFileTreeSource(maskedTree), tagExtractor = CountingTagExtractor(default = bogus)).scanAll()

        val song = db.songDao().observeAll().first().single()
        assertThat(song.title).isEqualTo("Song")
        assertThat(song.artist).isEqualTo("Artist")
        assertThat(song.album).isEqualTo("Album (1999)")
        assertThat(song.trackNo).isEqualTo(4)
        assertThat(song.year).isEqualTo(1999)
        assertThat(song.genre).isNull()
        // Unmasked fields keep the (here, deliberately bogus) tag value untouched.
        assertThat(song.albumArtist).isEqualTo("WRONG ALBUM ARTIST")
        assertThat(song.composer).isEqualTo("Real Composer")
        assertThat(song.comment).isEqualTo("Real Comment")
    }

    @Test
    fun `a tag mask set on an ancestor folder applies to descendant folders' files too`() = runBlocking<Unit> {
        val rootId = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main"))
        val artistId = db.folderDao().upsert(
            Folder(rootId = rootId, relPath = "Artist", disabledTagFields = setOf(TagMaskField.ARTIST)),
        )
        db.folderDao().upsert(Folder(rootId = rootId, relPath = "Artist/Album", parentId = artistId))
        val nested = mapOf(
            "main" to listOf(dir("main/Artist", "Artist")),
            "main/Artist" to listOf(dir("main/Artist/Album", "Album")),
            "main/Artist/Album" to listOf(file("main/Artist/Album/01 Song.flac", "01 Song.flac")),
        )

        db.scanner(FakeFileTreeSource(nested)).scanAll()

        // Neither the file's tags nor the Album folder's own (empty) mask disable ARTIST; only
        // the Artist ancestor's mask does.
        assertThat(db.songDao().observeAll().first().single().artist).isEqualTo("Artist")
    }

    @Test
    fun `scanAll pregenerates waveforms when the setting is on`() = runBlocking<Unit> {
        db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "main"))
        val settings = fakeSettingsRepository(
            extras = mapOf("practice.waveformGeneration" to DefaultWaveformPregenerator.MODE_PREGENERATE),
        )
        val repo = mockk<WaveformRepository>(relaxed = true)
        val songTree = mapOf(
            "main" to listOf(dir("main/Artist", "Artist")),
            "main/Artist" to listOf(file("main/Artist/Song.flac", "Song.flac")),
        )

        db.scanner(
            FakeFileTreeSource(songTree),
            settings = settings,
            waveformPregenerator = DefaultWaveformPregenerator(repo, settings),
        ).scanAll()

        val song = db.songDao().observeAll().first().single()
        coVerify { repo.loadPeaks(match { it.id == song.id }, false) }
    }
}
