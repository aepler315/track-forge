package dev.trackforge.player.core.data.output

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.model.ReverbPreset
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** §21.3 R21.3-20 output-profile precedence (§12 R12-21, §19.4 R19.4-01). */
class PlaybackDspBuilderTest {

    private val boundEq = EqPreset(id = "bound-eq", name = "Bound", preampDb = -3f, bands = listOf(EqBandSpec(gainDb = 4f)))
    private val boundRev = ReverbPreset(id = "bound-rev", name = "Hall", wet = 0.6f)

    private suspend fun builder(settings: MapSettings): PlaybackDspBuilder {
        val eq = EqPresetStore(settings)
        val rev = ReverbPresetStore(settings)
        eq.saveLibrary(listOf(boundEq))
        rev.saveLibrary(listOf(boundRev))
        return PlaybackDspBuilder(settings, eq, rev)
    }

    @Test
    fun `bound EQ reverb and limiter beat the global toggles`() = runTest {
        val settings = MapSettings(mapOf("eq.enabled" to "false", "reverb.enabled" to "false", "audio.limiter" to "true"))
        val profile = OutputProfile(
            deviceKey = "WIRED",
            displayName = "Wired",
            eqPresetId = boundEq.id,
            reverbPresetId = boundRev.id,
            limiterOn = false,
        )
        val config = builder(settings).build(song = null, profile = profile)
        assertThat(config.eqEnabled).isTrue()
        assertThat(config.eqPreampDb).isEqualTo(-3f)
        assertThat(config.reverbEnabled).isTrue()
        assertThat(config.reverbWet).isEqualTo(0.6f)
        assertThat(config.limiterOn).isFalse()
    }

    @Test
    fun `bound limiter on beats a global limiter off`() = runTest {
        val settings = MapSettings(mapOf("audio.limiter" to "false"))
        val config = builder(settings).build(null, OutputProfile("USB", "USB", limiterOn = true))
        assertThat(config.limiterOn).isTrue()
    }

    @Test
    fun `null limiter and unbound presets follow the globals`() = runTest {
        val settings = MapSettings(mapOf("eq.enabled" to "true", "reverb.enabled" to "false", "audio.limiter" to "false"))
        val config = builder(settings).build(null, OutputProfile("SPEAKER", "Phone", limiterOn = null))
        assertThat(config.limiterOn).isFalse()
        assertThat(config.eqEnabled).isTrue()
        assertThat(config.reverbEnabled).isFalse()
    }

    @Test
    fun `globals apply with no profile and output gain stays unity`() = runTest {
        val settings = MapSettings(mapOf("audio.limiter" to "true", "eq.enabled" to "false"))
        val config = builder(settings).build(null, profile = null)
        assertThat(config.limiterOn).isTrue()
        assertThat(config.eqEnabled).isFalse()
        assertThat(config.masterVolume).isEqualTo(1f)
    }

    @Test
    fun `unknown bluetooth device resolves to the neutral default profile`() = runTest {
        val settings = MapSettings(mapOf("eq.enabled" to "false"))
        val store = OutputProfileStore(settings)
        store.upsert(OutputProfile("bt:aaaa", "Headphones", eqPresetId = boundEq.id, limiterOn = false))
        val profile = store.resolveActive("bt:bbbb")
        assertThat(profile.deviceKey).isEqualTo(OutputProfile.KEY_BT_DEFAULT)
        val config = builder(settings).build(null, profile)
        assertThat(config.eqEnabled).isFalse()
        assertThat(config.limiterOn).isTrue()
    }

    @Test
    fun `profile sample rate beats the global forced rate`() = runTest {
        val settings = MapSettings(mapOf("audio.sampleRate" to "48000"))
        val b = builder(settings)
        assertThat(b.sampleRatePolicyHz(OutputProfile("USB", "USB", sampleRateOverride = 96_000))).isEqualTo(96_000)
        assertThat(b.sampleRatePolicyHz(OutputProfile("USB", "USB"))).isEqualTo(48_000)
        settings.setValue("audio.sampleRate", "match_source")
        assertThat(b.sampleRatePolicyHz(null)).isNull()
    }
}
