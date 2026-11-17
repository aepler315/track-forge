package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.LibraryHealthDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemRegistryDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class CueSheetScannerTest {

    @Test
    fun `sidecar cue creates child tracks and hides the source file`() = runTest {
        val cueText = """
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

        val tree = mapOf(
            "tree://main" to listOf(
                file("doc://Album.flac", "Album.flac"),
                file("doc://Album.cue", "Album.cue"),
            ),
        )
        val contents = mapOf("doc://Album.cue" to cueText.toByteArray(Charsets.UTF_8))
        val fileTree = FakeFileTreeSource(tree, contents)

        val upserted = mutableListOf<Song>()
        val songDao = mockk<SongDao> {
            coEvery { findByIdentity(any(), any(), any()) } returns null
            coEvery { findByDocUri(any()) } answers {
                val uri = firstArg<String>()
                upserted.lastOrNull { it.docUri == uri }?.let {
                    // Assign synthetic ids like Room would.
                    if (it.id == 0L) it.copy(id = (upserted.indexOf(it) + 1).toLong()) else it
                } ?: upserted.lastOrNull { it.docUri == uri }
            }
            coEvery { findByNormKey(any()) } returns null
            coEvery { upsert(any()) } answers {
                val song = firstArg<Song>()
                val withId = if (song.id == 0L) song.copy(id = (upserted.size + 1).toLong()) else song
                upserted.removeAll { it.docUri == withId.docUri }
                upserted += withId
                withId.id
            }
            coEvery { getByRoot(any()) } answers { upserted.toList() }
            coEvery { markMissing(any()) } returns Unit
        }

        // findByDocUri needs live lookup after upsert — re-stub with real list.
        coEvery { songDao.findByDocUri(any()) } answers {
            val uri = firstArg<String>()
            upserted.lastOrNull { it.docUri == uri }
        }

        val folderDao = mockk<FolderDao> {
            coEvery { getAll() } returns emptyList()
            coEvery { findByRelPath(any(), any()) } returns null
            coEvery { upsert(any()) } returns 1L
        }
        val rootDao = mockk<RootDao> {
            coEvery { getAllEnabled() } returns listOf(
                Root(id = 1, type = RootType.MAIN, treeUri = "tree://main", enabled = true, sortOrder = 0),
            )
        }
        val healthDao = mockk<LibraryHealthDao>(relaxed = true)
        val stemRegistryDao = mockk<StemRegistryDao> {
            every { observeAll() } returns flowOf(emptyList())
            coEvery { upsertAll(any()) } returns Unit
        }

        val tags = object : TagExtractor {
            override suspend fun extract(docUri: String) = ExtractedTags(
                title = "Album",
                artist = "Artist",
                albumArtist = null,
                album = "Album",
                trackNo = null,
                trackTotal = null,
                discNo = null,
                year = null,
                genre = null,
                composer = null,
                comment = null,
                durationMs = 180_000,
                codec = "flac",
                sampleRate = 44100,
                bitrate = null,
                channels = 2,
            )
        }

        val scanner = FolderScanner(
            fileTreeSource = fileTree,
            tagExtractor = tags,
            rootDao = rootDao,
            folderDao = folderDao,
            songDao = songDao,
            variantDao = mockk(relaxed = true),
            stemSetDao = mockk(relaxed = true),
            stemDao = mockk(relaxed = true),
            stemRegistryDao = stemRegistryDao,
            settingsRepository = fakeSettingsRepository(preferCueSplit = true, hideCueSource = true),
            libraryHealthDao = healthDao,
        )

        scanner.scanAll()

        val children = upserted.filter { it.isCueChild }
        assertThat(children).hasSize(2)
        assertThat(children.map { it.title }).containsExactly("Intro", "Main").inOrder()
        assertThat(children[0].cueStartMs).isEqualTo(0L)
        assertThat(children[0].cueEndMs).isEqualTo(60_000L)
        assertThat(children[1].cueStartMs).isEqualTo(60_000L)

        val source = upserted.last { it.docUri == "doc://Album.flac" }
        assertThat(source.isCueSource).isTrue()
    }
}
