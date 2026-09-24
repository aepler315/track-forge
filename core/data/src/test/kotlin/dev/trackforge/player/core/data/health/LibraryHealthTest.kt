package dev.trackforge.player.core.data.health

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LibraryHealthIssue
import org.junit.jupiter.api.Test

class LibraryHealthTest {

    @Test
    fun `buckets skip empty types and keep spec order`() {
        val issues = listOf(
            issue(HealthIssueType.DUPLICATE_MAIN, "b.flac"),
            issue(HealthIssueType.ORPHAN_INSTRUMENTAL, "a.flac"),
            issue(HealthIssueType.DUPLICATE_MAIN, "c.flac"),
        )
        val buckets = LibraryHealth.buckets(issues)
        assertThat(buckets.map { it.first }).containsExactly(
            HealthIssueType.ORPHAN_INSTRUMENTAL,
            HealthIssueType.DUPLICATE_MAIN,
        ).inOrder()
        assertThat(buckets[0].second).hasSize(1)
        assertThat(buckets[1].second).hasSize(2)
    }

    @Test
    fun `empty issues yield no buckets`() {
        assertThat(LibraryHealth.buckets(emptyList())).isEmpty()
    }

    @Test
    fun `only orphan types can rebind to a main`() {
        assertThat(LibraryHealth.canRebind(HealthIssueType.ORPHAN_INSTRUMENTAL)).isTrue()
        assertThat(LibraryHealth.canRebind(HealthIssueType.ORPHAN_STEM_SET)).isTrue()
        assertThat(LibraryHealth.canRebind(HealthIssueType.DUPLICATE_MAIN)).isFalse()
        assertThat(LibraryHealth.canRebind(HealthIssueType.UNMATCHED_STEM_FILE)).isFalse()
        assertThat(LibraryHealth.canRebind(HealthIssueType.BROKEN_CUE)).isFalse()
        assertThat(LibraryHealth.canRebind(HealthIssueType.DECODE_FAILURE)).isFalse()
    }

    private fun issue(type: HealthIssueType, path: String) = LibraryHealthIssue(
        type = type,
        docUri = "doc://$path",
        relPath = path,
        rootId = 1,
    )
}
