package dev.trackforge.player.core.data.output

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DspSettingsObserverTest {

    @Test
    fun `initial snapshot does not re-apply, a change re-applies once after debounce`() = runTest {
        val settings = MapSettings()
        var emissions = 0
        val job = launch { DspSettingsObserver.changes(settings).collect { emissions++ } }
        runCurrent()
        advanceTimeBy(100)
        assertThat(emissions).isEqualTo(0)

        settings.setValue("eq.enabled", "true")
        runCurrent()
        assertThat(emissions).isEqualTo(0) // still inside the debounce window
        advanceTimeBy(DspSettingsObserver.DEBOUNCE_MS + 1)
        assertThat(emissions).isEqualTo(1)
        job.cancel()
    }

    @Test
    fun `a burst of slider changes coalesces into one re-apply`() = runTest {
        val settings = MapSettings()
        var emissions = 0
        val job = launch { DspSettingsObserver.changes(settings).collect { emissions++ } }
        runCurrent()
        repeat(5) { i ->
            settings.setValue("audio.rgPreampDb", "${i * 0.5f}")
            advanceTimeBy(5)
        }
        advanceTimeBy(DspSettingsObserver.DEBOUNCE_MS + 1)
        assertThat(emissions).isEqualTo(1)
        job.cancel()
    }

    @Test
    fun `unrelated keys do not re-apply`() = runTest {
        val settings = MapSettings()
        var emissions = 0
        val job = launch { DspSettingsObserver.changes(settings).collect { emissions++ } }
        runCurrent()
        settings.setValue("ui.theme", "dark")
        advanceTimeBy(1_000)
        assertThat(emissions).isEqualTo(0)
        job.cancel()
    }

    @Test
    fun `every key the builder reads is observed`() {
        assertThat(DspSettingsObserver.DSP_KEYS).containsAtLeast(
            "audio.limiter",
            "eq.enabled",
            "reverb.enabled",
            OutputProfileStore.KEY,
            "devices.perDeviceRules",
            "practice.formantPreserve",
        )
    }
}
