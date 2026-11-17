package dev.trackforge.player.core.data

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.PracticeState
import org.junit.jupiter.api.Test

class PracticeMemoryTest {

    /** §11 R11-28 (BN-261): tag BPM seeds only an unset BPM, within the tap-tempo range. */
    @Test
    fun `tag BPM seeds an unset BPM only`() {
        val unset = PracticeState(songId = 1)
        assertThat(PracticeMemory.withTagBpm(unset, 128f).bpm).isEqualTo(128f)
        assertThat(PracticeMemory.withTagBpm(unset, null).bpm).isEqualTo(0f)
        assertThat(PracticeMemory.withTagBpm(unset, 5f).bpm).isEqualTo(0f)
        assertThat(PracticeMemory.withTagBpm(unset, 999f).bpm).isEqualTo(0f)
        assertThat(PracticeMemory.withTagBpm(unset, Float.NaN).bpm).isEqualTo(0f)
        val tapped = unset.copy(bpm = 92.5f)
        assertThat(PracticeMemory.withTagBpm(tapped, 128f)).isEqualTo(tapped)
    }

    @Test
    fun `blank and true mean memory on`() {
        assertThat(PracticeMemory.isOn("")).isTrue()
        assertThat(PracticeMemory.isOn("true")).isTrue()
        assertThat(PracticeMemory.isOn("false")).isFalse()
    }

    @Test
    fun `effective returns stored overlay when memory is on`() {
        val stored = PracticeState(
            songId = 3,
            speedPct = 75,
            pitchSemitones = 2,
            trimDb = -3f,
            notes = "bridge",
            channelIso = PracticeState.ISO_LEFT,
            activeLoopId = 9L,
        )
        val got = PracticeMemory.effective(stored, memoryOn = true)
        assertThat(got).isEqualTo(stored)
    }

    @Test
    fun `effective returns defaults when memory is off`() {
        val stored = PracticeState(
            songId = 3,
            speedPct = 75,
            pitchSemitones = 2,
            trimDb = -3f,
            notes = "bridge",
            formantPreserve = false,
            activeLoopId = 9L,
        )
        val got = PracticeMemory.effective(stored, memoryOn = false, formantPreserve = true)
        assertThat(got.speedPct).isEqualTo(100)
        assertThat(got.pitchSemitones).isEqualTo(0)
        assertThat(got.trimDb).isEqualTo(0f)
        assertThat(got.notes).isEmpty()
        assertThat(got.activeLoopId).isNull()
        assertThat(got.formantPreserve).isTrue()
        assertThat(got.songId).isEqualTo(3)
    }
}
