package dev.trackforge.player.feature.settings

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.eq.EqEditSessionFactory
import dev.trackforge.player.core.data.eq.EqEditTarget
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.EqSwapGeneration
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** §19.5 live preview + Revert, §12 [R12-22] write target, through the real stores. */
@OptIn(ExperimentalCoroutinesApi::class)
class EqEditorControllerTest {

    private val userPreset = EqPreset(
        id = "hd650",
        name = "HD 650",
        preampDb = -4f,
        bands = listOf(EqBandSpec("Peak", 100f, 3f, 0.7f)),
    )

    private class Env(val settings: CountingSettings) {
        val store = EqPresetStore(settings)
        val profiles = OutputProfileStore(settings)
        val factory = EqEditSessionFactory(store, profiles)
    }

    private suspend fun env(bindWiredTo: String?): Env {
        val e = Env(CountingSettings())
        e.store.saveLibrary(listOf(EqPreset.flat(), userPreset))
        e.profiles.upsert(e.profiles.resolve(OutputProfile.KEY_WIRED).copy(eqPresetId = bindWiredTo))
        e.settings.writes.clear()
        return e
    }

    /** The preview loop runs in backgroundScope, which advanceUntilIdle does not drive. */
    private fun TestScope.settle() {
        advanceTimeBy(1_000)
        runCurrent()
    }

    private suspend fun TestScope.controller(e: Env): EqEditorController {
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        return EqEditorController(backgroundScope, session, throttleMs = 50)
    }

    private suspend fun TestScope.controller(e: Env, swaps: EqSwapGeneration): EqEditorController =
        EqEditorController(backgroundScope, e.factory.open(OutputProfile.KEY_WIRED), throttleMs = 50, swaps = swaps)

    @Test
    fun `an audible A-B toggle announces a chain swap before its write (R12-15)`() = runTest {
        val e = env(bindWiredTo = null)
        val swaps = EqSwapGeneration()
        val c = controller(e, swaps)
        runCurrent()
        c.mutate { it.setPreamp(-6f) } // B differs from A
        settle()
        assertThat(swaps.current).isEqualTo(0) // an edit ramps

        c.mutate { it.toggleAb() }
        settle()
        assertThat(swaps.current).isEqualTo(1)
        assertThat(e.store.getWorking().preampDb).isEqualTo(0f) // A is heard

        c.mutate { it.dragBand(0, 200f, 4f, null) } // a drag on A ramps
        settle()
        assertThat(swaps.current).isEqualTo(1)

        c.mutate { it.toggleAb() }
        settle()
        assertThat(swaps.current).isEqualTo(2)
        assertThat(e.store.getWorking().preampDb).isEqualTo(-6f)
    }

    @Test
    fun `a toggle between identical slots neither writes nor swaps`() = runTest {
        val e = env(bindWiredTo = null)
        val swaps = EqSwapGeneration()
        val c = controller(e, swaps)
        runCurrent()
        c.mutate { it.toggleAb() }
        settle()
        assertThat(e.settings.writes).isEmpty()
        assertThat(swaps.current).isEqualTo(0)
        c.mutate { it.setPreamp(-3f) } // an edit on the newly heard slot is not a swap
        settle()
        assertThat(swaps.current).isEqualTo(0)
    }

    @Test
    fun `an audible Revert is a swap, a silent one is not`() = runTest {
        val e = env(bindWiredTo = null)
        val swaps = EqSwapGeneration()
        val c = controller(e, swaps)
        runCurrent()
        c.revert().join()
        assertThat(swaps.current).isEqualTo(0)
        c.mutate { it.setPreamp(-9f) }
        settle()
        c.revert().join()
        settle()
        assertThat(swaps.current).isEqualTo(1)
        assertThat(e.store.getWorking().preampDb).isEqualTo(0f)
    }

    @Test
    fun `opening the editor writes nothing`() = runTest {
        val e = env(bindWiredTo = null)
        controller(e)
        settle()
        assertThat(e.settings.writes).isEmpty()
    }

    @Test
    fun `edits go live to the global working set when unbound`() = runTest {
        val e = env(bindWiredTo = null)
        val c = controller(e)
        runCurrent()
        c.mutate { it.setPreamp(-7f) }
        settle()
        assertThat(e.store.getWorking().preampDb).isEqualTo(-7f)
    }

    @Test
    fun `edits go live to the bound user preset`() = runTest {
        val e = env(bindWiredTo = "hd650")
        val c = controller(e)
        runCurrent()
        assertThat(c.target.value).isInstanceOf(EqEditTarget.BoundPreset::class.java)
        c.mutate { it.updateBand(0) { b -> b.copy(gainDb = -9f) } }
        settle()
        assertThat(e.store.getById("hd650")!!.bands.single().gainDb).isEqualTo(-9f)
    }

    @Test
    fun `a drag burst is throttled and the last value always lands`() = runTest {
        val e = env(bindWiredTo = null)
        val c = controller(e)
        runCurrent()
        for (i in 1..40) {
            c.mutate { it.setPreamp(-i * 0.5f) }
            advanceTimeBy(5) // 200 Hz pointer events
        }
        settle()
        val workingWrites = e.settings.writes.count { it == EqPresetStore.WORKING_KEY }
        assertThat(workingWrites).isAtMost(6)
        assertThat(workingWrites).isAtLeast(2)
        assertThat(e.store.getWorking().preampDb).isEqualTo(-20f)
    }

    @Test
    fun `A-B toggle pushes the heard slot`() = runTest {
        val e = env(bindWiredTo = "hd650")
        val c = controller(e)
        runCurrent()
        c.mutate { it.setPreamp(-12f) }
        settle()
        assertThat(e.store.getById("hd650")!!.preampDb).isEqualTo(-12f)

        c.mutate { it.toggleAb() } // A = original
        settle()
        assertThat(e.store.getById("hd650")!!.preampDb).isEqualTo(-4f)

        c.mutate { it.toggleAb() } // back to B
        settle()
        assertThat(e.store.getById("hd650")!!.preampDb).isEqualTo(-12f)
    }

    @Test
    fun `revert restores the entry state in storage and in the model`() = runTest {
        val e = env(bindWiredTo = "hd650")
        val c = controller(e)
        runCurrent()
        c.mutate { it.setPreamp(-12f).removeBand(0) }
        settle()
        c.revert()
        settle()
        assertThat(c.model.value.dirty).isFalse()
        assertThat(e.store.getById("hd650")).isEqualTo(userPreset)
    }

    @Test
    fun `save moves the revert point`() = runTest {
        val e = env(bindWiredTo = null)
        val c = controller(e)
        runCurrent()
        c.mutate { it.setPreamp(-5f) }
        c.save()
        settle()
        c.mutate { it.setPreamp(-15f) }
        settle()
        c.revert()
        settle()
        assertThat(e.store.getWorking().preampDb).isEqualTo(-5f)
    }

    @Test
    fun `closing lands an edit the throttle was still holding back`() = runTest {
        val e = env(bindWiredTo = null)
        // Stand-in for viewModelScope, which is cancelled before onCleared calls close().
        val vmScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val c = EqEditorController(vmScope, e.factory.open(OutputProfile.KEY_WIRED), 50, backgroundScope)
        runCurrent()
        c.mutate { it.setPreamp(-3f) }
        runCurrent() // first value is written at once, then the throttle waits
        c.mutate { it.setPreamp(-6f) }
        advanceTimeBy(5)
        runCurrent()
        assertThat(e.store.getWorking().preampDb).isEqualTo(-3f)

        vmScope.cancel()
        c.close()
        settle()
        assertThat(e.store.getWorking().preampDb).isEqualTo(-6f)
    }

    @Test
    fun `closing without pending edits writes nothing`() = runTest {
        val e = env(bindWiredTo = null)
        val c = controller(e)
        settle()
        c.close()
        settle()
        assertThat(e.settings.writes).isEmpty()

        val e2 = env(bindWiredTo = null)
        val c2 = controller(e2)
        runCurrent()
        c2.mutate { it.setPreamp(-8f) }
        settle()
        val writes = e2.settings.writes.size
        c2.close()
        settle()
        assertThat(e2.settings.writes).hasSize(writes)
    }

    @Test
    fun `bound built-in forks on the first edit and revert unforks`() = runTest {
        val e = env(bindWiredTo = "flat")
        val c = controller(e)
        runCurrent()
        c.mutate { it.addBand().updateBand(0) { b -> b.copy(gainDb = 6f) } }
        settle()
        assertThat(c.target.value).isInstanceOf(EqEditTarget.BoundPreset::class.java)
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).eqPresetId).startsWith("custom-")

        c.revert()
        settle()
        assertThat(c.target.value).isInstanceOf(EqEditTarget.BoundBuiltIn::class.java)
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).eqPresetId).isEqualTo("flat")
    }
}

/** In-memory [SettingsRepository] that records the key of every write. */
internal class CountingSettings : SettingsRepository {
    val writes = mutableListOf<String>()
    private val flows = mutableMapOf<String, MutableStateFlow<String>>()
    private fun flow(key: String) = flows.getOrPut(key) { MutableStateFlow("") }

    override fun observeValue(key: String): Flow<String> = flow(key)

    override suspend fun setValue(key: String, value: String) {
        writes += key
        flow(key).value = value
    }

    override val instrumentalSuffixes: Flow<List<String>> = flowOf(emptyList())
    override val stemsSuffixes: Flow<List<String>> = flowOf(emptyList())
    override val lenientIgnoreLeadingTrackNumbers: Flow<Boolean> = flowOf(false)
    override val respectNoMedia: Flow<Boolean> = flowOf(true)
    override val ignorePatterns: Flow<List<String>> = flowOf(emptyList())
    override val minimumDurationFilterEnabled: Flow<Boolean> = flowOf(false)
    override val minimumDurationSeconds: Flow<Int> = flowOf(0)
    override val preferCueSplit: Flow<Boolean> = flowOf(true)
    override val hideCueSource: Flow<Boolean> = flowOf(true)
    override val statsCountThresholdPercent: Flow<Int> = flowOf(50)
    override val statsCountThresholdMinutes: Flow<Int> = flowOf(4)
    override suspend fun setInstrumentalSuffixes(value: List<String>) = Unit
    override suspend fun setStemsSuffixes(value: List<String>) = Unit
    override suspend fun setLenientIgnoreLeadingTrackNumbers(value: Boolean) = Unit
    override suspend fun setRespectNoMedia(value: Boolean) = Unit
    override suspend fun setIgnorePatterns(value: List<String>) = Unit
    override suspend fun setMinimumDurationFilterEnabled(value: Boolean) = Unit
    override suspend fun setMinimumDurationSeconds(value: Int) = Unit
    override suspend fun setPreferCueSplit(value: Boolean) = Unit
    override suspend fun setHideCueSource(value: Boolean) = Unit
    override suspend fun setStatsCountThresholdPercent(value: Int) = Unit
    override suspend fun setStatsCountThresholdMinutes(value: Int) = Unit
}
