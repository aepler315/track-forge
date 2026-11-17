package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §5 R5-05 / R5-20: the prepare-skip scan stops at the queue end unless repeat-queue wraps. */
class UnplayableSkipTest {

    @Test
    fun `without repeat the scan stops at the queue end and never replays history`() {
        val visited = mutableListOf<Int>()
        // Rows 0 and 1 are playable history; 3 and 4 after the current row 2 are not.
        val result = UnplayableSkip.nextPlayableIndex(size = 5, from = 2, repeatQueue = false) {
            visited += it
            it < 2
        }
        assertThat(result).isNull()
        assertThat(visited).containsExactly(3, 4).inOrder()
    }

    @Test
    fun `without repeat the first playable row after the current one wins`() {
        assertThat(UnplayableSkip.nextPlayableIndex(5, 1, false) { it == 3 || it == 4 }).isEqualTo(3)
    }

    @Test
    fun `repeat-queue wraps once and stops before the current row`() {
        val visited = mutableListOf<Int>()
        val result = UnplayableSkip.nextPlayableIndex(4, 2, true) {
            visited += it
            it == 1
        }
        assertThat(result).isEqualTo(1)
        assertThat(visited).containsExactly(3, 0, 1).inOrder()

        val none = mutableListOf<Int>()
        assertThat(UnplayableSkip.nextPlayableIndex(3, 1, true) { none += it; false }).isNull()
        assertThat(none).containsExactly(2, 0).inOrder()
    }

    @Test
    fun `a current row outside the queue has no successor`() {
        assertThat(UnplayableSkip.nextPlayableIndex(3, -1, true) { true }).isNull()
        assertThat(UnplayableSkip.nextPlayableIndex(0, 0, true) { true }).isNull()
    }
}
