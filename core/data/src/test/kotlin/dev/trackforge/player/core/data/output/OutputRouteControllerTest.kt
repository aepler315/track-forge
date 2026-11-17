package dev.trackforge.player.core.data.output

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.data.playback.AudioEngine
import dev.trackforge.player.core.data.playback.EnginePlaybackState
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.engine.audio.OutputConfig
import dev.trackforge.player.engine.audio.PerformanceMode
import dev.trackforge.player.engine.audio.ResamplerQuality
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * §19.4 stream options reach the engine (BN-263): AAudio performance mode, bit depth, buffer size
 * (bursts) and resampler quality go through [AudioEngine.configureOutput] with the same forced
 * rate the stream rebuild uses, on start and on every change.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OutputRouteControllerTest {

    private class Rig(val settings: MapSettings, val engine: AudioEngine, val controller: OutputRouteController)

    private fun TestScope.rig(initial: Map<String, String>): Rig {
        val settings = MapSettings(initial)
        val engine = mockk<AudioEngine>(relaxed = true) {
            every { state } returns MutableStateFlow(EnginePlaybackState())
        }
        val monitor = mockk<AudioRouteMonitor>(relaxed = true) { every { deviceKey } returns MutableStateFlow("SPEAKER") }
        val reverb = ReverbPresetStore(settings)
        val controller = OutputRouteController(
            monitor = monitor,
            profiles = OutputProfileStore(settings),
            dspBuilder = PlaybackDspBuilder(settings, EqPresetStore(settings), reverb),
            audioEngine = engine,
            playback = mockk<PlaybackController>(relaxed = true),
            dspSettingsObserver = mockk(relaxed = true),
            settings = settings,
            scope = backgroundScope,
            reverbPresets = reverb,
        )
        return Rig(settings, engine, controller)
    }

    @Test
    fun `start pushes the stream options with the forced rate`() = runTest(UnconfinedTestDispatcher()) {
        val rig = rig(
            mapOf(
                SettingsKeys.AAUDIO_PERF_MODE to "low_latency",
                SettingsKeys.BIT_DEPTH to "24",
                SettingsKeys.BUFFER_SIZE to "4x",
                SettingsKeys.RESAMPLER_QUALITY to "audiophile",
                "audio.sampleRate" to "96000",
            ),
        )
        rig.controller.start()
        runCurrent()

        verify {
            rig.engine.configureOutput(
                OutputConfig(
                    performanceMode = PerformanceMode.LowLatency,
                    bitDepth = 24,
                    bufferFrames = -4,
                    resamplerQuality = ResamplerQuality.Audiophile,
                    forcedRateHz = 96000,
                ),
            )
        }
        verify { rig.engine.rebuildStream(96000, any(), any()) }
    }

    @Test
    fun `a changed option is pushed once and an unrelated write pushes nothing`() = runTest(UnconfinedTestDispatcher()) {
        val rig = rig(emptyMap())
        rig.controller.start()
        runCurrent()
        verify(exactly = 1) { rig.engine.configureOutput(OutputConfig()) }

        rig.settings.setValue(SettingsKeys.RESAMPLER_QUALITY, "fast")
        runCurrent()
        verify(exactly = 1) { rig.engine.configureOutput(OutputConfig(resamplerQuality = ResamplerQuality.Fast)) }

        rig.settings.setValue(SettingsKeys.AAUDIO_PERF_MODE, "power_saving")
        runCurrent()
        verify(exactly = 1) {
            rig.engine.configureOutput(
                OutputConfig(performanceMode = PerformanceMode.PowerSaving, resamplerQuality = ResamplerQuality.Fast),
            )
        }

        rig.settings.setValue("ui.theme", "dark")
        runCurrent()
        verify(exactly = 3) { rig.engine.configureOutput(any()) }
    }

    @Test
    fun `stream option keys are the four plan rows`() {
        assertThat(OutputRouteController.STREAM_KEYS).containsExactly(
            "audio.aaudioPerfMode", "audio.bitDepth", "audio.bufferSize", "audio.resamplerQuality",
        )
    }

    @Test
    fun `burst buffer sizes map to negative burst counts`() {
        assertThat(OutputConfig.fromSettings(null, null, "1x", null).bufferFrames).isEqualTo(-1)
        assertThat(OutputConfig.fromSettings(null, null, "8x", null).bufferFrames).isEqualTo(-8)
        assertThat(OutputConfig.fromSettings(null, null, "auto", null).bufferFrames).isEqualTo(0)
        assertThat(OutputConfig.fromSettings(null, null, "manual", null).bufferFrames).isEqualTo(0)
        assertThat(OutputConfig.fromSettings(null, null, "bogusx", null).bufferFrames).isEqualTo(0)
    }
}
