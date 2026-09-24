package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SpeedTrainerTest {

    @Test
    fun `start uses clamped config at start percent`() {
        val state = SpeedTrainer.start(SpeedTrainer.Config(startPct = 70, incrementPct = 2, passesPerStep = 3, targetPct = 100))
        assertThat(state.running).isTrue()
        assertThat(state.currentPct).isEqualTo(70)
        assertThat(state.passesAtStep).isEqualTo(0)
        assertThat(state.completed).isFalse()
    }

    @Test
    fun `three passes then increment`() {
        var state = SpeedTrainer.start(
            SpeedTrainer.Config(startPct = 70, incrementPct = 2, passesPerStep = 3, targetPct = 100),
        )
        state = SpeedTrainer.onPass(state)
        state = SpeedTrainer.onPass(state)
        assertThat(state.currentPct).isEqualTo(70)
        assertThat(state.passesAtStep).isEqualTo(2)
        state = SpeedTrainer.onPass(state)
        assertThat(state.currentPct).isEqualTo(72)
        assertThat(state.passesAtStep).isEqualTo(0)
        assertThat(state.completed).isFalse()
    }

    @Test
    fun `scripted run reaches target and continues`() {
        var state = SpeedTrainer.start(
            SpeedTrainer.Config(startPct = 50, incrementPct = 10, passesPerStep = 1, targetPct = 70),
        )
        state = SpeedTrainer.onPass(state)
        assertThat(state.currentPct).isEqualTo(60)
        assertThat(state.completed).isFalse()
        state = SpeedTrainer.onPass(state)
        assertThat(state.currentPct).isEqualTo(70)
        assertThat(state.completed).isTrue()
        assertThat(state.running).isTrue()
        val held = SpeedTrainer.onPass(state)
        assertThat(held.currentPct).isEqualTo(70)
        assertThat(held.completed).isTrue()
    }

    @Test
    fun `on-complete stop ends the run at target`() {
        var state = SpeedTrainer.start(
            SpeedTrainer.Config(
                startPct = 90,
                incrementPct = 10,
                passesPerStep = 1,
                targetPct = 100,
                onComplete = SpeedTrainer.OnComplete.STOP,
            ),
        )
        state = SpeedTrainer.onPass(state)
        assertThat(state.currentPct).isEqualTo(100)
        assertThat(state.completed).isTrue()
        assertThat(state.running).isFalse()
    }

    @Test
    fun `decreasing increment walks down to target`() {
        var state = SpeedTrainer.start(
            SpeedTrainer.Config(startPct = 100, incrementPct = -25, passesPerStep = 1, targetPct = 50),
        )
        state = SpeedTrainer.onPass(state)
        assertThat(state.currentPct).isEqualTo(75)
        state = SpeedTrainer.onPass(state)
        assertThat(state.currentPct).isEqualTo(50)
        assertThat(state.completed).isTrue()
    }

    @Test
    fun `wrong-sign increment is flipped toward the target`() {
        val c = SpeedTrainer.Config(startPct = 70, incrementPct = -2, targetPct = 100).clamp()
        assertThat(c.incrementPct).isEqualTo(2)
    }

    @Test
    fun `round-trip defaults json`() {
        val original = SpeedTrainer.Config(startPct = 70, incrementPct = 2, passesPerStep = 3, targetPct = 100)
        val parsed = SpeedTrainer.parseConfig(SpeedTrainer.encodeConfig(original))
        assertThat(parsed).isEqualTo(original)
        assertThat(SpeedTrainer.parseConfig("")).isEqualTo(SpeedTrainer.Config())
        assertThat(SpeedTrainer.parseConfig("not-json")).isEqualTo(SpeedTrainer.Config())
    }
}
