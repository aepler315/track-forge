package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class LongTrackMemoryTest {

    private val tenMin = 10 * 60_000L

    @Test
    fun `short tracks never resume or store`() {
        assertThat(LongTrackMemory.resumePositionMs(200_000, 60_000, tenMin, enabled = true)).isNull()
        assertThat(LongTrackMemory.storePositionMs(200_000, 60_000, tenMin, enabled = true)).isNull()
    }

    @Test
    fun `disabled memory never resumes`() {
        assertThat(
            LongTrackMemory.resumePositionMs(15 * 60_000L, 60_000, tenMin, enabled = false),
        ).isNull()
    }

    @Test
    fun `long track resumes from last position`() {
        assertThat(
            LongTrackMemory.resumePositionMs(15 * 60_000L, 90_000, tenMin, enabled = true),
        ).isEqualTo(90_000L)
    }

    @Test
    fun `finished long track does not resume`() {
        val duration = 15 * 60_000L
        val nearEnd = duration * 96 / 100
        assertThat(LongTrackMemory.resumePositionMs(duration, nearEnd, tenMin, enabled = true)).isNull()
        assertThat(LongTrackMemory.storePositionMs(duration, nearEnd, tenMin, enabled = true)).isEqualTo(0L)
    }

    @Test
    fun `mid-track persist keeps the position`() {
        assertThat(
            LongTrackMemory.storePositionMs(15 * 60_000L, 120_000, tenMin, enabled = true),
        ).isEqualTo(120_000L)
    }

    @Test
    fun `threshold is strict - exactly the threshold does not qualify`() {
        assertThat(LongTrackMemory.applies(tenMin, tenMin, enabled = true)).isFalse()
        assertThat(LongTrackMemory.applies(tenMin + 1, tenMin, enabled = true)).isTrue()
    }
}