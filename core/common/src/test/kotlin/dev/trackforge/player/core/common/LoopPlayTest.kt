package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class LoopPlayTest {

    @Test
    fun `parse inf and blank as infinite`() {
        assertThat(LoopPlay.parseCount("inf")).isEqualTo(LoopPlay.INFINITE)
        assertThat(LoopPlay.parseCount("∞")).isEqualTo(LoopPlay.INFINITE)
        assertThat(LoopPlay.parseCount("")).isEqualTo(LoopPlay.INFINITE)
        assertThat(LoopPlay.parseCount("4")).isEqualTo(4)
        assertThat(LoopPlay.parseCount("0")).isEqualTo(LoopPlay.INFINITE)
    }

    @Test
    fun `infinite always wraps`() {
        assertThat(LoopPlay.shouldWrap(0, 1)).isTrue()
        assertThat(LoopPlay.shouldWrap(0, 99)).isTrue()
    }

    @Test
    fun `finite N wraps until the Nth play completes`() {
        assertThat(LoopPlay.shouldWrap(2, 1)).isTrue()
        assertThat(LoopPlay.shouldWrap(2, 2)).isFalse()
        assertThat(LoopPlay.shouldWrap(4, 3)).isTrue()
        assertThat(LoopPlay.shouldWrap(4, 4)).isFalse()
    }

    @Test
    fun `label uses infinity glyph`() {
        assertThat(LoopPlay.label(0)).isEqualTo("∞")
        assertThat(LoopPlay.label(8)).isEqualTo("8")
    }
}
