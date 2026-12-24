package dev.trackforge.player.core.data.health

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LibraryHealthIssue
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.VariantMode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** BN-465: why a song has no instrumental or stems. */
class VariantGapFinderTest {
    private val song = Song(
        id = 1, folderId = 1, normKey = "k", fileName = "08 Hysteria.flac", docUri = "content://x", title = "Hysteria",
        artist = "Muse", albumArtist = null, album = "Absolution", durationMs = 1, relPath = "Muse/Absolution/08 Hysteria.flac",
    )
    private val instRoot = Root(id = 2, type = RootType.INSTRUMENTAL, treeUri = "content://i", sortOrder = 1)

    private fun issue(id: Long, relPath: String, type: HealthIssueType = HealthIssueType.ORPHAN_INSTRUMENTAL) =
        LibraryHealthIssue(id = id, type = type, docUri = "content://$id", relPath = relPath, rootId = 2)

    private fun finder(roots: List<Root>, issues: List<LibraryHealthIssue> = emptyList(), scanning: Boolean = false) = VariantGapFinder(
        mockk<LibraryRepository> { every { observeRoots() } returns flowOf(roots) },
        mockk<LibraryHealthRepository> { every { observeIssues() } returns flowOf(issues) },
        mockk<ScanScheduler> { every { observeScanning() } returns flowOf(scanning) },
    )

    @Test
    fun `the reason`() = runTest {
        suspend fun reason(mode: VariantMode, roots: List<Root>, scanning: Boolean = false) =
            finder(roots, scanning = scanning).explain(song, mode).reason
        assertThat(reason(VariantMode.INST, emptyList())).isEqualTo(VariantGap.Reason.NO_FOLDER)
        assertThat(reason(VariantMode.STEMS, listOf(instRoot))).isEqualTo(VariantGap.Reason.NO_FOLDER)
        assertThat(reason(VariantMode.INST, listOf(instRoot.copy(enabled = false)))).isEqualTo(VariantGap.Reason.NO_FOLDER)
        assertThat(reason(VariantMode.INST, listOf(instRoot), scanning = true)).isEqualTo(VariantGap.Reason.SCANNING)
        assertThat(reason(VariantMode.INST, listOf(instRoot.copy(availability = RootAvailability.UNMOUNTED))))
            .isEqualTo(VariantGap.Reason.FOLDER_UNAVAILABLE)
        assertThat(reason(VariantMode.INST, listOf(instRoot))).isEqualTo(VariantGap.Reason.NO_MATCH)
    }

    @Test
    fun `the expected place and similar orphans, the same artist first`() = runTest {
        val gap = finder(
            listOf(instRoot),
            listOf(
                issue(1, "Def Leppard/Hysteria/Hysteria.flac"),
                issue(2, "Muse/Absolution/Hysteria (Karaoke Take).flac"),
                issue(3, "Muse/Absolution/Time Is Running Out.flac"),
                issue(4, "Muse/Hysteria", HealthIssueType.ORPHAN_STEM_SET),
            ),
        ).explain(song, VariantMode.INST)
        assertThat(gap.expectedPath).isEqualTo("Muse/Absolution/08 Hysteria (Instrumental)")
        assertThat(gap.candidates.map { it.issueId }).containsExactly(2L, 1L).inOrder()
    }
}
