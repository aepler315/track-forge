package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.engine.audio.OutputConfig
import dev.trackforge.player.engine.audio.OutputStreamInfo
import dev.trackforge.player.engine.audio.PerformanceMode
import dev.trackforge.player.engine.audio.ResamplerQuality
import org.junit.jupiter.api.Test

/** §19.4 audio settings → engine output config, and the native stream-info decoding. */
class OutputConfigMappingTest {

    @Test
    fun `registry values map onto the engine config`() {
        val config = OutputConfig.fromSettings(
            performanceMode = "low_latency",
            bitDepth = "24",
            bufferSize = "1024",
            resamplerQuality = "audiophile",
            forcedRateHz = 96000,
            supportedRates = listOf(48000, 96000, 96000, -1),
        )
        assertThat(config.performanceMode).isEqualTo(PerformanceMode.LowLatency)
        assertThat(config.bitDepth).isEqualTo(24)
        assertThat(config.bufferFrames).isEqualTo(1024)
        assertThat(config.resamplerQuality).isEqualTo(ResamplerQuality.Audiophile)
        assertThat(config.forcedRateHz).isEqualTo(96000)
        assertThat(config.supportedRates).containsExactly(48000, 96000).inOrder()
    }

    @Test
    fun `defaults and unknown values fall back to auto`() {
        val config = OutputConfig.fromSettings(
            performanceMode = "auto",
            bitDepth = "auto",
            bufferSize = "manual",
            resamplerQuality = null,
        )
        assertThat(config).isEqualTo(OutputConfig())
        // 32-float is a float stream, not 32-bit integer (BN-032).
        assertThat(OutputConfig.fromSettings(null, "32f", null, null).bitDepth).isEqualTo(32)
        assertThat(OutputConfig.fromSettings("power_saving", "16", "0", "fast").let {
            Triple(it.performanceMode, it.bitDepth, it.resamplerQuality)
        }).isEqualTo(Triple(PerformanceMode.PowerSaving, 16, ResamplerQuality.Fast))
    }

    @Test
    fun `ordinals match the native enums`() {
        assertThat(PerformanceMode.entries.map { it.ordinal }).containsExactly(0, 1, 2).inOrder()
        assertThat(PerformanceMode.LowLatency.ordinal).isEqualTo(1)
        assertThat(PerformanceMode.PowerSaving.ordinal).isEqualTo(2)
        assertThat(ResamplerQuality.Fast.ordinal).isEqualTo(0)
        assertThat(ResamplerQuality.Audiophile.ordinal).isEqualTo(2)
    }

    @Test
    fun `stream info decodes the native array`() {
        val info = OutputStreamInfo.fromNative(intArrayOf(96000, 24, 192, 384, 4096, 1))
        assertThat(info.sampleRate).isEqualTo(96000)
        assertThat(info.integerBits).isEqualTo(24)
        assertThat(info.framesPerBurst).isEqualTo(192)
        assertThat(info.bufferFrames).isEqualTo(384)
        assertThat(info.bufferCapacityFrames).isEqualTo(4096)
        assertThat(info.performanceMode).isEqualTo(PerformanceMode.LowLatency)
        assertThat(info.formatLabel).isEqualTo("PCM 24-bit")
        assertThat(OutputStreamInfo.fromNative(intArrayOf(48000, 0, 0, 0, 0, 0)).formatLabel).isEqualTo("float32")
        assertThat(OutputStreamInfo.fromNative(null)).isEqualTo(OutputStreamInfo())
    }
}
