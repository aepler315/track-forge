package dev.trackforge.player.core.data.eq

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.output.MapSettings
import dev.trackforge.player.core.data.output.PlaybackDspBuilder
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.model.OutputProfile
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** §12 [R12-15] host wiring of `DspConfig.eqSwapGen` (BN-145 exit (a), BN-165). */
class EqSwapGenerationTest {

    private val working = EqPreset(
        id = "working",
        name = "Working",
        bands = listOf(EqBandSpec("Peak", 100f, 3f, 0.7f), EqBandSpec("HighShelf", 8_000f, -2f, 0.7f)),
    )
    private val other = EqPreset(id = "other", name = "Other", bands = listOf(EqBandSpec("Peak", 250f, 1f, 1f)))

    private class Env(val settings: MapSettings) {
        val swaps = EqSwapGeneration()
        val eq = EqPresetStore(settings)
        val builder = PlaybackDspBuilder(settings, eq, ReverbPresetStore(settings), swaps)
        suspend fun gen(profile: OutputProfile? = null) = builder.build(song = null, profile = profile).eqSwapGen
    }

    private suspend fun env(): Env {
        val e = Env(MapSettings(mapOf("eq.enabled" to "true")))
        e.eq.saveLibrary(listOf(EqPreset.flat(), other))
        e.eq.saveWorking(working)
        return e
    }

    @Test
    fun `unrelated rebuilds keep the generation, so they never crossfade`() = runTest {
        val e = env()
        val first = e.gen()
        assertThat(e.gen()).isEqualTo(first)
        e.settings.setValue("audio.limiter", "false")
        e.settings.setValue("audio.rgPreampDb", "-3")
        assertThat(e.gen()).isEqualTo(first)
    }

    @Test
    fun `gain, frequency and Q edits ramp (no new generation)`() = runTest {
        val e = env()
        val first = e.gen()
        e.eq.saveWorking(working.copy(preampDb = -2f, bands = working.bands.map { it.copy(gainDb = 6f, freqHz = 300f, q = 2f) }))
        assertThat(e.gen()).isEqualTo(first)
    }

    @Test
    fun `band add, remove, type change and EQ on-off are swaps`() = runTest {
        val e = env()
        var last = e.gen()
        fun changed(now: Int): Boolean = (now != last).also { last = now }

        e.eq.saveWorking(working.copy(bands = working.bands + EqBandSpec("Notch", 60f, 0f, 8f)))
        assertThat(changed(e.gen())).isTrue()
        e.eq.saveWorking(working)
        assertThat(changed(e.gen())).isTrue()
        e.eq.saveWorking(working.copy(bands = listOf(working.bands[0].copy(type = "LowShelf"), working.bands[1])))
        assertThat(changed(e.gen())).isTrue()
        e.settings.setValue("eq.enabled", "false")
        assertThat(changed(e.gen())).isTrue()
        assertThat(changed(e.gen())).isFalse() // and it stays put while nothing changes
        e.settings.setValue("eq.enabled", "true")
        assertThat(changed(e.gen())).isTrue()
    }

    @Test
    fun `a profile bound to another preset is a swap`() = runTest {
        val e = env()
        val first = e.gen(OutputProfile(OutputProfile.KEY_WIRED, "Wired"))
        val bound = e.gen(OutputProfile(OutputProfile.KEY_WIRED, "Wired", eqPresetId = "other"))
        assertThat(bound).isNotEqualTo(first)
    }

    @Test
    fun `an announced swap reaches the next build once`() = runTest {
        val e = env()
        val first = e.gen()
        e.swaps.bump()
        val swapped = e.gen()
        assertThat(swapped).isNotEqualTo(first)
        assertThat(e.gen()).isEqualTo(swapped)
    }

    @Test
    fun `a wseq import into the working set is announced as a swap`() = runTest {
        val e = env()
        val importer = WseqImporter(e.eq, e.swaps)
        val first = e.gen()
        val outcome = importer.importBytes(WseqCodec.encode(working.copy(name = "Imported")).toByteArray())
        assertThat(outcome).isInstanceOf(WseqImporter.Outcome.Imported::class.java)
        assertThat(e.gen()).isNotEqualTo(first) // same shape, still a crossfade
    }
}
