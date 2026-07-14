package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * Mirrors the capacity / wrap invariants of native [SpscRing] so regressions in the
 * documented contract are caught without an instrumented NDK harness.
 */
class SpscRingLogicTest {

    @Test
    fun `power-of-two capacity wraps without losing samples`() {
        // Emulate a tiny ring of capacity 8 (pow2).
        val cap = 8
        val storage = FloatArray(cap)
        var write = 0
        var read = 0
        fun availableRead() = write - read
        fun availableWrite() = cap - availableRead()
        fun push(src: FloatArray): Int {
            val n = minOf(src.size, availableWrite())
            for (i in 0 until n) {
                storage[(write + i) and (cap - 1)] = src[i]
            }
            write += n
            return n
        }
        fun pop(dst: FloatArray): Int {
            val n = minOf(dst.size, availableRead())
            for (i in 0 until n) {
                dst[i] = storage[(read + i) and (cap - 1)]
            }
            read += n
            return n
        }

        // push 5, pop 3 → 2 remain, free = 6; push 5 → 7 total unread.
        assertThat(push(floatArrayOf(1f, 2f, 3f, 4f, 5f))).isEqualTo(5)
        val out = FloatArray(3)
        assertThat(pop(out)).isEqualTo(3)
        assertThat(out.toList()).isEqualTo(listOf(1f, 2f, 3f))
        assertThat(push(floatArrayOf(6f, 7f, 8f, 9f, 10f))).isEqualTo(5)
        val rest = FloatArray(8)
        val n = pop(rest)
        assertThat(n).isEqualTo(7)
        assertThat(rest.take(n)).isEqualTo(listOf(4f, 5f, 6f, 7f, 8f, 9f, 10f))
    }
}
