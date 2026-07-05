package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemRegistryDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.VariantType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

private fun dir(docUri: String, name: String) = FileTreeEntry(name, docUri, isDirectory = true, size = 0, mtime = 0)
private fun file(docUri: String, name: String) = FileTreeEntry(name, docUri, isDirectory = false, size = 4096, mtime = 1_700_000_000L)

private class FakeFileTreeSource(private val tree: Map<String, List<FileTreeEntry>>) : FileTreeSource {
    override suspend fun listChildren(treeUri: String): List<FileTreeEntry> = tree[treeUri].orEmpty()
}

private class NullTagExtractor : TagExtractor {
    override suspend fun extract(docUri: String): ExtractedTags? = null
}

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
        val folderDao = mockk<FolderDao> {
            coEvery { findByRelPath(any(), any()) } returns null
            coEvery { upsert(any()) } returns 100L
        }
        val songDao = mockk<SongDao> {
            coEvery { findByDocUri(any()) } returns null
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
            coEvery { upsert(any()) } returns Unit
        }
        val stemSetDao = mockk<StemSetDao> {
            coEvery { getBySong(any()) } returns null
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
}
