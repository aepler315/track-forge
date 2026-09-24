package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PracticeNameTest {

    @Test
    fun `trims and collapses whitespace`() {
        assertThat(PracticeName.normalize("  Solo   lick  ", "Loop 1")).isEqualTo("Solo lick")
    }

    @Test
    fun `blank falls back to the previous name`() {
        assertThat(PracticeName.normalize("   ", "Intro")).isEqualTo("Intro")
        assertThat(PracticeName.normalize("", "")).isEqualTo("Untitled")
    }

    @Test
    fun `caps length`() {
        val long = "x".repeat(PracticeName.MAX_LENGTH + 20)
        assertThat(PracticeName.normalize(long, "n")).hasLength(PracticeName.MAX_LENGTH)
    }
}
