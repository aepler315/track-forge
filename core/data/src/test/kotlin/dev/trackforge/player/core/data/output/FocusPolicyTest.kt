package dev.trackforge.player.core.data.output

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.output.FocusPolicy.TransientAction
import dev.trackforge.player.core.data.playback.SimulatedAudioEngine
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.Test

class FocusPolicyTest {

    private val normal = 0

    @Test
    fun `plain transient loss always pauses regardless of the setting`() {
        assertThat(FocusPolicy.onTransientLoss(canDuck = false, transientSetting = "duck", audioMode = normal))
            .isEqualTo(TransientAction.PAUSE)
    }

    @Test
    fun `may-duck loss follows the transient focus setting`() {
        assertThat(FocusPolicy.onTransientLoss(canDuck = true, transientSetting = "duck", audioMode = normal))
            .isEqualTo(TransientAction.DUCK)
        assertThat(FocusPolicy.onTransientLoss(canDuck = true, transientSetting = "", audioMode = normal))
            .isEqualTo(TransientAction.DUCK)
        assertThat(FocusPolicy.onTransientLoss(canDuck = true, transientSetting = "pause", audioMode = normal))
            .isEqualTo(TransientAction.PAUSE)
    }

    @Test
    fun `calls pause even when the loss may duck`() {
        for (mode in listOf(FocusPolicy.MODE_RINGTONE, FocusPolicy.MODE_IN_CALL, FocusPolicy.MODE_IN_COMMUNICATION)) {
            assertThat(FocusPolicy.onTransientLoss(canDuck = true, transientSetting = "duck", audioMode = mode))
                .isEqualTo(TransientAction.PAUSE_FOR_CALL)
        }
    }

    @Test
    fun `resume only what the interruption suppressed, per its toggle`() {
        assertThat(FocusPolicy.shouldResume(false, false, resumeAfterCall = true, resumeAfterInterruption = true))
            .isFalse()
        assertThat(FocusPolicy.shouldResume(true, true, resumeAfterCall = true, resumeAfterInterruption = false))
            .isTrue()
        assertThat(FocusPolicy.shouldResume(true, true, resumeAfterCall = false, resumeAfterInterruption = true))
            .isFalse()
        assertThat(FocusPolicy.shouldResume(true, false, resumeAfterCall = false, resumeAfterInterruption = true))
            .isTrue()
    }

    @Test
    fun `focus duck and sleep fade are independent attenuators`() {
        val gain = OutputGainMixer(SimulatedAudioEngine(TestScope()))
        gain.setFocusDuckDb(-12f)
        gain.setSleepFadeDb(-20f)
        assertThat(gain.totalDb).isEqualTo(-32f)
        gain.setFocusDuckDb(0f) // un-duck after a call keeps the sleep fade
        assertThat(gain.totalDb).isEqualTo(-20f)
        gain.setSleepFadeDb(0f)
        assertThat(gain.totalDb).isEqualTo(0f)
        gain.setFocusDuckDb(5f) // gains above unity are clamped
        assertThat(gain.totalDb).isEqualTo(0f)
    }
}
