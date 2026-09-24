package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class QueueTabTest {

    @Test
    fun `currentIndex finds the playing row or minus one`() {
        val ids = listOf(10L, 20L, 30L)
        assertThat(QueueTab.currentIndex(ids, 20L)).isEqualTo(1)
        assertThat(QueueTab.currentIndex(ids, 99L)).isEqualTo(-1)
        assertThat(QueueTab.currentIndex(ids, null)).isEqualTo(-1)
        assertThat(QueueTab.currentIndex(emptyList(), 10L)).isEqualTo(-1)
    }

    @Test
    fun `contextHeader summarizes count and current title`() {
        assertThat(QueueTab.contextHeader(0, null)).isEqualTo("Queue · 0 songs")
        assertThat(QueueTab.contextHeader(1, null)).isEqualTo("Queue · 1 song")
        assertThat(QueueTab.contextHeader(3, "  Helix  ")).isEqualTo("Queue · 3 songs · Helix")
        assertThat(QueueTab.contextHeader(2, "   ")).isEqualTo("Queue · 2 songs")
    }
}
