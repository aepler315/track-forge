package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** Pure §5 scanner rules: globs, quick-diff tolerance, move pairing, filtered walk. */
class ScanRulesTest {

    private fun filter(vararg patterns: String, noMedia: Boolean = true, minMs: Long? = null) =
        ScanFilter(noMedia, patterns.toList(), minMs)

    @Test
    fun `a pattern without a slash matches the last segment at any depth`() {
        val f = filter("*.tmp", "demo?")
        assertThat(f.isIgnored("a/b/c.tmp", isDirectory = false)).isTrue()
        assertThat(f.isIgnored("x.TMP", isDirectory = false)).isTrue()
        assertThat(f.isIgnored("a/demo1", isDirectory = true)).isTrue()
        assertThat(f.isIgnored("a/demo12", isDirectory = true)).isFalse()
        assertThat(f.isIgnored("a/c.flac", isDirectory = false)).isFalse()
    }

    @Test
    fun `anchored patterns, double star and directory-only patterns`() {
        val f = filter("Live/*", "**/Bonus/**", "Scratch/")
        assertThat(f.isIgnored("Live/x.flac", isDirectory = false)).isTrue()
        // A single star never crosses a segment.
        assertThat(f.isIgnored("Live/a/x.flac", isDirectory = false)).isFalse()
        assertThat(f.isIgnored("Other/Live/x.flac", isDirectory = false)).isFalse()
        assertThat(f.isIgnored("Bonus/x.flac", isDirectory = false)).isTrue()
        assertThat(f.isIgnored("A/B/Bonus/c/x.flac", isDirectory = false)).isTrue()
        assertThat(f.isIgnored("Scratch", isDirectory = true)).isTrue()
        assertThat(f.isIgnored("Deep/Scratch", isDirectory = true)).isTrue()
        assertThat(f.isIgnored("Scratch", isDirectory = false)).isFalse()
    }

    @Test
    fun `minimum duration is optional`() {
        assertThat(filter().passesMinimumDuration(0)).isTrue()
        assertThat(filter(minMs = 30_000).passesMinimumDuration(29_999)).isFalse()
        assertThat(filter(minMs = 30_000).passesMinimumDuration(30_000)).isTrue()
    }

    @Test
    fun `quick diff tolerates 2 s and whole-hour mtime shifts at equal size only`() {
        val t = 1_700_000_000_000L
        assertThat(ScanDiff.isUnchanged(100, t, 100, t)).isTrue()
        assertThat(ScanDiff.isUnchanged(100, t, 100, t + 2_000)).isTrue()
        assertThat(ScanDiff.isUnchanged(100, t, 100, t - 2_000)).isTrue()
        assertThat(ScanDiff.isUnchanged(100, t, 100, t + 2_001)).isFalse()
        assertThat(ScanDiff.isUnchanged(100, t, 100, t + 3_600_000)).isTrue()
        assertThat(ScanDiff.isUnchanged(100, t, 100, t - 3_600_000 + 1_000)).isTrue()
        assertThat(ScanDiff.isUnchanged(100, t, 100, t + 2 * 3_600_000)).isTrue()
        assertThat(ScanDiff.isUnchanged(100, t, 100, t + 1_800_000)).isFalse()
        assertThat(ScanDiff.isUnchanged(100, t, 101, t)).isFalse()
    }

    @Test
    fun `move pairing applies unique pairs only`() {
        val key = MovePairing.key("Song", "Band", "x.flac")
        val vanished = listOf(
            MovePairing.Vanished(1, 1000, 200_000, key),
            MovePairing.Vanished(2, 2000, 100_000, MovePairing.key(null, null, "Other.flac")),
            MovePairing.Vanished(3, 3000, 100_000, MovePairing.key("Twin", null, "a.flac")),
            MovePairing.Vanished(4, 3000, 100_000, MovePairing.key("Twin", null, "b.flac")),
        )
        val fresh = listOf(
            // ±500 ms and case/whitespace-folded tags match.
            MovePairing.Fresh("new/Song.flac", 1000, 200_450, MovePairing.key(" song ", "BAND", "Song.flac")),
            // Empty tags fall back to the filename stem.
            MovePairing.Fresh("new/Other.flac", 2000, 100_000, MovePairing.key("", null, "other.flac")),
            // Two identical candidates: ambiguous.
            MovePairing.Fresh("new/Twin.flac", 3000, 100_000, MovePairing.key("Twin", null, "Twin.flac")),
            // Duration off by more than 500 ms: no candidate.
            MovePairing.Fresh("new/Late.flac", 1000, 201_000, key),
        )
        val result = MovePairing.pair(vanished, fresh)
        assertThat(result.moves).containsExactly("new/Song.flac", 1L, "new/Other.flac", 2L)
        assertThat(result.ambiguous).containsExactly("new/Twin.flac", listOf(3L, 4L))
    }

    @Test
    fun `filtered walk prunes nomedia, ignored and dot directories without listing them`() = runTest {
        val tree = mapOf(
            "r" to listOf(dir("r/A", "A"), dir("r/.git", ".git"), dir("r/Skip", "Skip")),
            "r/A" to listOf(file("r/A/a.flac", "a.flac"), dir("r/A/N", "N")),
            "r/A/N" to listOf(file("r/A/N/.nomedia", ".nomedia"), file("r/A/N/n.flac", "n.flac")),
            "r/.git" to listOf(file("r/.git/g.flac", "g.flac")),
            "r/Skip" to listOf(file("r/Skip/s.flac", "s.flac")),
        )
        val source = FakeFileTreeSource(tree)
        val walk = source.walkFiltered("r", filter("Skip/"))
        assertThat(walk.files.map { it.relPath }).containsExactly("A/a.flac")
        assertThat(walk.directories.map { it.relPath }).containsExactly("A")
        assertThat(walk.rootChildCount).isEqualTo(3)
        // r, r/A, r/A/N listed; .git and Skip never listed.
        assertThat(source.listCalls).isEqualTo(3)
    }

    @Test
    fun `a failed listing anywhere fails the walk`() = runTest {
        val source = FakeFileTreeSource(
            mapOf("r" to listOf(dir("r/A", "A"))),
            failing = mapOf("r/A" to TreeQueryException.Kind.PERMISSION_LOST),
        )
        val thrown = runCatching { source.walkFiltered("r", filter()) }.exceptionOrNull()
        assertThat(thrown).isInstanceOf(TreeQueryException::class.java)
        assertThat((thrown as TreeQueryException).kind).isEqualTo(TreeQueryException.Kind.PERMISSION_LOST)
    }
}
