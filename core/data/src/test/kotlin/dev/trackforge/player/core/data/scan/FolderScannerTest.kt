package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemRegistryDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.data.waveform.DefaultWaveformPregenerator
import dev.trackforge.player.core.data.waveform.WaveformRepository
import dev.trackforge.player.core.model.VariantType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** Exercises the full §5/§6 scanner wiring (tree walk, normKey matching, stem canonicalization) with fakes — no Room needed. */
class FolderScannerTest {

    private val mainRoot = Root(id = 1, type = RootType.MAIN, treeUri = "main")
    private val instrumentalRoot = Root(id = 2, type = RootType.INSTRUMENTAL, treeUri = "inst")
    private val stemsRoot = Root(id = 3, type = RootType.STEMS, treeUri = "stems")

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
            file(
                "stems/.../04 Bat Country (Stems)/04 Bat Country (Bass).flac",
                "04 Bat Country (Bass).flac",
            ),
            file(
                "stems/.../04 Bat Country (Stems)/04 Bat Country (Drums).flac",
                "04 Bat Country (Drums).flac",
            ),
        ),
    )

    @Test
    fun `scanAll matches the Bat Country instrumental and stems to the main song`() = runTest {
        var capturedMainSong: Song? = null

        val rootDao = mockk<RootDao> {
            coEvery { getAllEnabled() } returns listOf(mainRoot, instrumentalRoot, stemsRoot)
        }
        var nextFolderId = 100L
        val folderDao = mockk<FolderDao> {
            coEvery { findByRelPath(any(), any()) } returns null
            coEvery { getAll() } returns emptyList()
            // A distinct id per folder, like real autoIncrement — a fixed constant here previously
            // gave the "Avenged Sevenfold" folder and its "City Of Evil" child the same id, which
            // (once FolderScanner started keying an ancestor-walk cache by that id) made the child
            // parentId-point at itself and infinite-loop effectiveDisabledTagFields.
            coEvery { upsert(any()) } answers { nextFolderId++ }
        }
        val songDao = mockk<SongDao> {
            coEvery { findByDocUri(any()) } returns null
            coEvery { getByRoot(any()) } returns emptyList()
            coEvery { upsert(any()) } answers {
                val song = firstArg<Song>()
                capturedMainSong = song
                42L
            }
            coEvery { findByNormKey(any()) } answers {
                capturedMainSong?.takeIf { it.normKey == firstArg<String>() }?.copy(id = 42L)
            }
        }
        val variantDao = mockk<VariantDao> {
            coEvery { findByDocUri(any()) } returns null
            coEvery { upsert(any()) } returns Unit
        }
        val stemSetDao = mockk<StemSetDao> {
            coEvery { getBySong(any()) } returns null
            coEvery { findByDirDocUri(any()) } returns null
            coEvery { upsert(any()) } returns 7L
        }
        val stemDao = mockk<StemDao> {
            coEvery { deleteByStemSet(any()) } returns Unit
            coEvery { upsertAll(any()) } returns listOf(1L, 2L)
        }
        val stemRegistryDao = mockk<StemRegistryDao> {
            coEvery { observeAll() } returns flowOf(
                listOf(
                    StemRegistryEntry("Bass", "bass", 0, 0),
                    StemRegistryEntry("Drums", "drum", 0, 1),
                ),
            )
        }

        val scanner = FolderScanner(
            fileTreeSource = FakeFileTreeSource(tree),
            tagExtractor = NullTagExtractor(),
            rootDao = rootDao,
            folderDao = folderDao,
            songDao = songDao,
            variantDao = variantDao,
            stemSetDao = stemSetDao,
            stemDao = stemDao,
            stemRegistryDao = stemRegistryDao,
            settingsRepository = fakeSettingsRepository(),
            libraryHealthDao = mockk(relaxed = true),
        )

        scanner.scanAll()

        assertThat(capturedMainSong?.normKey).isEqualTo("avenged sevenfold/city of evil/04 bat country")

        coVerify {
            variantDao.upsert(match { it.songId == 42L && it.type == VariantType.INSTRUMENTAL })
        }

        val stemsSlot = slot<List<Stem>>()
        coVerify { stemDao.upsertAll(capture(stemsSlot)) }
        assertThat(stemsSlot.captured.map { it.canonicalName }).containsExactly("Bass", "Drums")
        assertThat(stemsSlot.captured).isNotEmpty()
        stemsSlot.captured.forEach { assertThat(it.stemSetId).isEqualTo(7L) }
    }

    @Test
    fun `tag-masked fields are derived from the folder path instead of the untrusted embedded tag`() = runTest {
        val tree = mapOf(
            "main" to listOf(dir("main/Artist", "Artist")),
            "main/Artist" to listOf(dir("main/Artist/Album (1999)", "Album (1999)")),
            "main/Artist/Album (1999)" to listOf(
                file("main/Artist/Album (1999)/04 Song.flac", "04 Song.flac"),
            ),
        )
        var capturedSong: Song? = null

        val maskedFolder = Folder(
            id = 5,
            rootId = 1,
            relPath = "Artist/Album (1999)",
            disabledTagFields = setOf(
                TagMaskField.TITLE,
                TagMaskField.ARTIST,
                TagMaskField.ALBUM,
                TagMaskField.TRACK,
                TagMaskField.YEAR,
                TagMaskField.GENRE,
            ),
        )
        val rootDao = mockk<RootDao> {
            coEvery { getAllEnabled() } returns listOf(mainRoot)
        }
        val folderDao = mockk<FolderDao> {
            coEvery { getAll() } returns listOf(maskedFolder)
            coEvery { findByRelPath(1, "Artist/Album (1999)") } returns maskedFolder
        }
        val songDao = mockk<SongDao> {
            coEvery { findByDocUri(any()) } returns null
            coEvery { findByNormKey(any()) } returns null
            coEvery { getByRoot(any()) } returns emptyList()
            coEvery { upsert(any()) } answers {
                capturedSong = firstArg<Song>()
                1L
            }
        }
        val stemRegistryDao = mockk<StemRegistryDao> {
            coEvery { observeAll() } returns flowOf(emptyList())
            // An empty registry makes scanAll() seed it — stub the seed call, not just the read.
            coEvery { upsertAll(any()) } returns Unit
        }
        val tagExtractor = object : TagExtractor {
            override suspend fun extract(docUri: String) = ExtractedTags(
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
        }

        val scanner = FolderScanner(
            fileTreeSource = FakeFileTreeSource(tree),
            tagExtractor = tagExtractor,
            rootDao = rootDao,
            folderDao = folderDao,
            songDao = songDao,
            variantDao = mockk(relaxed = true),
            stemSetDao = mockk(relaxed = true),
            stemDao = mockk(relaxed = true),
            stemRegistryDao = stemRegistryDao,
            settingsRepository = fakeSettingsRepository(),
            libraryHealthDao = mockk(relaxed = true),
        )

        scanner.scanAll()

        val song = requireNotNull(capturedSong)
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
    fun `a tag mask set on an ancestor folder applies to descendant folders' files too`() = runTest {
        val tree = mapOf(
            "main" to listOf(dir("main/Artist", "Artist")),
            "main/Artist" to listOf(dir("main/Artist/Album", "Album")),
            "main/Artist/Album" to listOf(file("main/Artist/Album/01 Song.flac", "01 Song.flac")),
        )
        var capturedSong: Song? = null

        val artistFolder = Folder(id = 10, rootId = 1, relPath = "Artist", disabledTagFields = setOf(TagMaskField.ARTIST))
        val albumFolder = Folder(id = 11, rootId = 1, relPath = "Artist/Album", parentId = 10)

        val rootDao = mockk<RootDao> {
            coEvery { getAllEnabled() } returns listOf(mainRoot)
        }
        val folderDao = mockk<FolderDao> {
            coEvery { getAll() } returns listOf(artistFolder, albumFolder)
            coEvery { findByRelPath(1, "Artist/Album") } returns albumFolder
        }
        val songDao = mockk<SongDao> {
            coEvery { findByDocUri(any()) } returns null
            coEvery { findByNormKey(any()) } returns null
            coEvery { getByRoot(any()) } returns emptyList()
            coEvery { upsert(any()) } answers {
                capturedSong = firstArg<Song>()
                1L
            }
        }
        val stemRegistryDao = mockk<StemRegistryDao> {
            coEvery { observeAll() } returns flowOf(emptyList())
            // An empty registry makes scanAll() seed it — stub the seed call, not just the read.
            coEvery { upsertAll(any()) } returns Unit
        }

        val scanner = FolderScanner(
            fileTreeSource = FakeFileTreeSource(tree),
            tagExtractor = NullTagExtractor(),
            rootDao = rootDao,
            folderDao = folderDao,
            songDao = songDao,
            variantDao = mockk(relaxed = true),
            stemSetDao = mockk(relaxed = true),
            stemDao = mockk(relaxed = true),
            stemRegistryDao = stemRegistryDao,
            settingsRepository = fakeSettingsRepository(),
            libraryHealthDao = mockk(relaxed = true),
        )

        scanner.scanAll()

        val song = requireNotNull(capturedSong)
        // Neither the file's tags (NullTagExtractor returns empty tags) nor the Album folder's own
        // mask (empty) disable ARTIST; only the Artist ancestor's mask does.
        assertThat(song.artist).isEqualTo("Artist")
    }

    @Test
    fun `scanAll pregenerates waveforms when the setting is on`() = runTest {
        val playable = Song(
            id = 9,
            folderId = 1,
            normKey = "artist/album/song",
            fileName = "Song.flac",
            docUri = "main/Artist/Song.flac",
            title = "Song",
            artist = "Artist",
            albumArtist = null,
            album = "Album",
            durationMs = 1_000,
        )
        val rootDao = mockk<RootDao> {
            coEvery { getAllEnabled() } returns listOf(mainRoot)
        }
        val folderDao = mockk<FolderDao> {
            coEvery { getAll() } returns emptyList()
            coEvery { findByRelPath(any(), any()) } returns null
            coEvery { upsert(any()) } returns 1L
        }
        val songDao = mockk<SongDao> {
            coEvery { findByDocUri(any()) } returns null
            coEvery { findByNormKey(any()) } returns null
            coEvery { getByRoot(any()) } returns listOf(playable)
            coEvery { upsert(any()) } returns 9L
            coEvery { markMissing(any()) } returns Unit
        }
        val stemRegistryDao = mockk<StemRegistryDao> {
            coEvery { observeAll() } returns flowOf(emptyList())
            coEvery { upsertAll(any()) } returns Unit
        }
        val settings = fakeSettingsRepository(
            extras = mapOf("practice.waveformGeneration" to DefaultWaveformPregenerator.MODE_PREGENERATE),
        )
        val repo = mockk<WaveformRepository>(relaxed = true)
        val scanner = FolderScanner(
            fileTreeSource = FakeFileTreeSource(
                mapOf(
                    "main" to listOf(dir("main/Artist", "Artist")),
                    "main/Artist" to listOf(file("main/Artist/Song.flac", "Song.flac")),
                ),
            ),
            tagExtractor = NullTagExtractor(),
            rootDao = rootDao,
            folderDao = folderDao,
            songDao = songDao,
            variantDao = mockk(relaxed = true),
            stemSetDao = mockk(relaxed = true),
            stemDao = mockk(relaxed = true),
            stemRegistryDao = stemRegistryDao,
            settingsRepository = settings,
            libraryHealthDao = mockk(relaxed = true),
            waveformPregenerator = DefaultWaveformPregenerator(repo, settings),
        )

        scanner.scanAll()
        coVerify { repo.loadPeaks(playable, false) }
    }
}
