package dev.trackforge.player.core.data.eq

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.output.DspSettingsObserver
import dev.trackforge.player.core.data.output.MapSettings
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.data.output.PlaybackDspBuilder
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.model.ReverbPreset
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** §12 [R12-22]: reverb-editor edits write where the active route's reverb comes from (BN-164). */
class ReverbEditSessionTest {

    private val userPreset = ReverbPreset(id = "my-room", name = "My room", decaySec = 0.8f, wet = 0.2f)

    private class Env(val settings: MapSettings) {
        val store = ReverbPresetStore(settings)
        val profiles = OutputProfileStore(settings)
        val factory = ReverbEditSessionFactory(store, profiles)
        val builder = PlaybackDspBuilder(settings, EqPresetStore(settings), store)

        suspend fun played(routeKey: String) = builder.build(song = null, profile = profiles.resolveActive(routeKey))
    }

    private suspend fun env(bindWiredTo: String?, reverbGlobalOn: Boolean = true): Env {
        val e = Env(MapSettings(mapOf("reverb.enabled" to reverbGlobalOn.toString())))
        e.store.saveLibrary(ReverbPreset.builtins() + userPreset)
        val wired = e.profiles.resolve(OutputProfile.KEY_WIRED)
        e.profiles.upsert(wired.copy(reverbPresetId = bindWiredTo))
        return e
    }

    @Test
    fun `unbound profile edits the global working params and they play`() = runTest {
        val e = env(bindWiredTo = null)
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        assertThat(session.target).isEqualTo(ReverbEditTarget.Global)

        session.push(session.snapshot.copy(decaySec = 3.3f, wet = 0.4f))

        assertThat(e.store.getWorking().decaySec).isEqualTo(3.3f)
        assertThat(e.store.getById("my-room")).isEqualTo(userPreset)
        val config = e.played(OutputProfile.KEY_WIRED)
        assertThat(config.reverbEnabled).isTrue()
        assertThat(config.reverbDecaySec).isEqualTo(3.3f)
        assertThat(config.reverbWet).isEqualTo(0.4f)
    }

    @Test
    fun `bound user preset is edited in place and plays with the global toggle off`() = runTest {
        val e = env(bindWiredTo = "my-room", reverbGlobalOn = false)
        val workingBefore = e.store.getWorking()
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        assertThat(session.target).isInstanceOf(ReverbEditTarget.BoundPreset::class.java)
        assertThat(session.snapshot.decaySec).isEqualTo(0.8f)

        session.push(session.snapshot.copy(preDelayMs = 55f))

        val stored = e.store.getById("my-room")!!
        assertThat(stored.name).isEqualTo("My room")
        assertThat(stored.preDelayMs).isEqualTo(55f)
        assertThat(e.store.getWorking()).isEqualTo(workingBefore)
        val config = e.played(OutputProfile.KEY_WIRED)
        assertThat(config.reverbEnabled).isTrue()
        assertThat(config.reverbPreDelayMs).isEqualTo(55f)
    }

    @Test
    fun `binding by name resolves to the preset`() = runTest {
        val e = env(bindWiredTo = "My room")
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        assertThat((session.target as ReverbEditTarget.BoundPreset).presetId).isEqualTo("my-room")
    }

    @Test
    fun `a bound built-in forks to Custom on the first audible change and Revert undoes it`() = runTest {
        val e = env(bindWiredTo = "hall")
        val hall = e.store.getById("hall")!!
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        assertThat(session.target).isInstanceOf(ReverbEditTarget.BoundBuiltIn::class.java)

        // Opening and nudging back to the built-in's own values never forks.
        session.push(session.snapshot)
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).reverbPresetId).isEqualTo("hall")

        session.push(session.snapshot.copy(wet = 0.5f))
        val forkId = e.profiles.resolve(OutputProfile.KEY_WIRED).reverbPresetId!!
        assertThat(forkId).startsWith("custom-reverb-")
        assertThat(e.store.getById(forkId)!!.wet).isEqualTo(0.5f)
        assertThat(e.store.getById("hall")).isEqualTo(hall) // the built-in is untouched
        assertThat(e.played(OutputProfile.KEY_WIRED).reverbWet).isEqualTo(0.5f)
        assertThat(session.target).isInstanceOf(ReverbEditTarget.BoundPreset::class.java)

        session.revert()
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).reverbPresetId).isEqualTo("hall")
        assertThat(e.store.getById(forkId)).isNull()
        assertThat(session.target).isInstanceOf(ReverbEditTarget.BoundBuiltIn::class.java)
    }

    @Test
    fun `an existing preset id is never reused for the fork`() = runTest {
        val e = env(bindWiredTo = "plate")
        val taken = ReverbEditSessionFactory.customIdFor(e.profiles.resolve(OutputProfile.KEY_WIRED))
        e.store.upsert(ReverbPreset(id = taken, name = "Someone else's"))
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        session.push(session.snapshot.copy(decaySec = 4f))
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).reverbPresetId).isEqualTo("$taken-2")
        assertThat(e.store.getById(taken)!!.name).isEqualTo("Someone else's")
    }

    @Test
    fun `out-of-range drafts are clamped to what plays`() = runTest {
        val e = env(bindWiredTo = null)
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        session.push(session.snapshot.copy(decaySec = 99f, diffusion = 2f, wetLowCutHz = 5f))
        val w = e.store.getWorking()
        assertThat(w.decaySec).isEqualTo(10f)
        assertThat(w.diffusion).isEqualTo(0.95f)
        assertThat(w.wetLowCutHz).isEqualTo(20f)
    }

    @Test
    fun `every key a reverb edit writes re-applies DSP live`() {
        assertThat(DspSettingsObserver.DSP_KEYS).containsAtLeast(
            ReverbPresetStore.WORKING_KEY,
            ReverbPresetStore.LIBRARY_KEY,
            OutputProfileStore.KEY,
            "reverb.enabled",
        )
    }
}
