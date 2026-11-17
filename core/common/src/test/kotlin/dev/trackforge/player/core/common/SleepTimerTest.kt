package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SleepTimerTest {

    @Test
    fun `blank parses to defaults`() {
        val c = SleepTimer.parseConfig("")
        assertThat(c.durationMin).isEqualTo(30)
        assertThat(c.fadeSec).isEqualTo(10)
        assertThat(c.finishCurrent).isTrue()
    }

    @Test
    fun `garbage json falls back to defaults`() {
        assertThat(SleepTimer.parseConfig("not-json").durationMin).isEqualTo(30)
    }

    @Test
    fun `encode round-trips and clamps`() {
        val raw = SleepTimer.encodeConfig(SleepTimer.Config(durationMin = 999, fadeSec = -4, finishCurrent = false))
        val c = SleepTimer.parseConfig(raw)
        assertThat(c.durationMin).isEqualTo(180)
        assertThat(c.fadeSec).isEqualTo(0)
        assertThat(c.finishCurrent).isFalse()
    }

    @Test
    fun `formatRemaining uses m ss then h mm ss`() {
        assertThat(SleepTimer.formatRemaining(0)).isEqualTo("0:00")
        assertThat(SleepTimer.formatRemaining(1_000)).isEqualTo("0:01")
        assertThat(SleepTimer.formatRemaining(90_000)).isEqualTo("1:30")
        assertThat(SleepTimer.formatRemaining(3_661_000)).isEqualTo("1:01:01")
    }

    @Test
    fun `presets are 15 30 45 60`() {
        assertThat(SleepTimer.PRESETS_MIN).containsExactly(15, 30, 45, 60).inOrder()
    }
}
