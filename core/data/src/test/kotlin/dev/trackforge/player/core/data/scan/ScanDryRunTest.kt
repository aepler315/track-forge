package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.VariantMatching
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

/**
 * §18.0 [R18.0-03] dry-run preview (BN-262): "N matched / N orphans" for a variant tree and the
 * include/exclude counts of the §5 rules, computed with the scanner's own walk and normKeys and
 * without writing anything.
 */
class ScanDryRunTest {

    private val mainTree = mapOf(
        "tree://main" to listOf(dir("doc://m/Artist", "Artist"), dir("doc://m/.cache", ".cache")),
        "doc://m/Artist" to listOf(dir("doc://m/Artist/Album", "Album")),
        "doc://m/Artist/Album" to listOf(
            file("doc://m/Artist/Album/01 One.flac", "01 One.flac"),
            file("doc://m/Artist/Album/02 Two.flac", "02 Two.flac"),
            file("doc://m/Artist/Album/03 Three.flac", "03 Three.flac"),
            file("doc://m/Artist/Album/cover.jpg", "cover.jpg"),
            file("doc://m/Artist/Album/draft.tmp.flac", "draft.tmp.flac"),
        ),
        "doc://m/.cache" to listOf(file("doc://m/.cache/x.flac", "x.flac")),
    )

    private val instTree = mapOf(
        "tree://inst" to listOf(dir("doc://i/Artist", "Artist")),
        "doc://i/Artist" to listOf(dir("doc://i/Artist/Album", "Album")),
        "doc://i/Artist/Album" to listOf(
            file("doc://i/Artist/Album/01 One (Instrumental).flac", "01 One (Instrumental).flac"),
            file("doc://i/Artist/Album/02 Two.flac", "02 Two.flac"),
            file("doc://i/Artist/Album/09 Bonus (Instrumental).flac", "09 Bonus (Instrumental).flac"),
        ),
    )

    private val stemsTree = mapOf(
        "tree://stems" to listOf(dir("doc://s/Artist", "Artist")),
        "doc://s/Artist" to listOf(dir("doc://s/Artist/Album", "Album")),
        "doc://s/Artist/Album" to listOf(
            dir("doc://s/Artist/Album/01 One (Stems)", "01 One (Stems)"),
            dir("doc://s/Artist/Album/07 Missing", "07 Missing"),
        ),
        "doc://s/Artist/Album/01 One (Stems)" to listOf(
            file("doc://s/one/drums.flac", "drums.flac"),
            file("doc://s/one/bass.flac", "bass.flac"),
        ),
        "doc://s/Artist/Album/07 Missing" to listOf(file("doc://s/miss/drums.flac", "drums.flac")),
    )

    private fun dryRun(roots: List<Root> = listOf(Root(id = 1, type = RootType.MAIN, treeUri = "tree://main"))): ScanDryRun {
        val settings = mockk<SettingsRepository> {
            every { instrumentalSuffixes } returns flowOf(VariantMatching.DEFAULT_INSTRUMENTAL_SUFFIXES)
            every { stemsSuffixes } returns flowOf(VariantMatching.DEFAULT_STEMS_SUFFIXES)
            every { lenientIgnoreLeadingTrackNumbers } returns flowOf(false)
            every { respectNoMedia } returns flowOf(true)
            every { ignorePatterns } returns flowOf(listOf("*.tmp.*"))
        }
        val library = mockk<LibraryRepository> { every { observeRoots() } returns flowOf(roots) }
        return ScanDryRun(FakeFileTreeSource(mainTree + instTree + stemsTree), settings, library)
    }

    @Test
    fun `main tree preview counts what the rules include and exclude`() = runBlocking<Unit> {
        val preview = dryRun().preview("tree://main", RootType.MAIN)
        assertThat(preview.included).isEqualTo(3) // cover.jpg is not audio
        assertThat(preview.ignoredFiles).isEqualTo(1) // draft.tmp.flac by the ignore glob
        assertThat(preview.excludedDirs).isEqualTo(1) // .cache (dot-directory)
        assertThat(preview.error).isNull()
    }

    @Test
    fun `instrumentals preview matches mirrored files against the main tree`() = runBlocking<Unit> {
        val preview = dryRun().preview("tree://inst", RootType.INSTRUMENTAL)
        // "01 One (Instrumental)" and "02 Two" match; "09 Bonus" has no main song.
        assertThat(preview.included).isEqualTo(3)
        assertThat(preview.matched).isEqualTo(2)
        assertThat(preview.orphans).isEqualTo(1)
        assertThat(preview.orphanSamples).containsExactly("Artist/Album/09 Bonus (Instrumental).flac")
    }

    @Test
    fun `stems preview matches stem-set directories`() = runBlocking<Unit> {
        val preview = dryRun().preview("tree://stems", RootType.STEMS)
        assertThat(preview.included).isEqualTo(2)
        assertThat(preview.matched).isEqualTo(1)
        assertThat(preview.orphans).isEqualTo(1)
        assertThat(preview.orphanSamples).containsExactly("Artist/Album/07 Missing")
    }

    @Test
    fun `with no enabled main root every variant is an orphan`() = runBlocking<Unit> {
        val disabled = Root(id = 1, type = RootType.MAIN, treeUri = "tree://main", enabled = false)
        val preview = dryRun(listOf(disabled)).preview("tree://inst", RootType.INSTRUMENTAL)
        assertThat(preview.matched).isEqualTo(0)
        assertThat(preview.orphans).isEqualTo(3)
    }

    @Test
    fun `an unreadable tree reports an error instead of an empty preview`() = runBlocking<Unit> {
        val settings = mockk<SettingsRepository>(relaxed = true) {
            every { instrumentalSuffixes } returns flowOf(emptyList())
            every { stemsSuffixes } returns flowOf(emptyList())
            every { lenientIgnoreLeadingTrackNumbers } returns flowOf(false)
            every { respectNoMedia } returns flowOf(true)
            every { ignorePatterns } returns flowOf(emptyList())
        }
        val library = mockk<LibraryRepository> { every { observeRoots() } returns flowOf(emptyList()) }
        val tree = FakeFileTreeSource(emptyMap(), failing = mapOf("tree://gone" to TreeQueryException.Kind.PERMISSION_LOST))
        val preview = ScanDryRun(tree, settings, library).preview("tree://gone", RootType.MAIN)
        assertThat(preview.error).isNotNull()
    }
}
