package dev.trackforge.player.core.data.eq

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.output.MapSettings
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.data.output.PlaybackDspBuilder
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.model.OutputProfile
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** §12 [R12-22]: band-editor edits write where the active route's EQ comes from (and are audible). */
class EqEditSessionTest {

    private val userPreset = EqPreset(
        id = "hd650",
        name = "HD 650",
        preampDb = -4f,
        bands = listOf(EqBandSpec(type = "Peak", freqHz = 100f, gainDb = 3f, q = 0.7f)),
    )
    private val edited = listOf(EqBandSpec(type = "HighShelf", freqHz = 8000f, gainDb = -5f, q = 0.7f))

    private class Env(val settings: MapSettings) {
        val store = EqPresetStore(settings)
        val profiles = OutputProfileStore(settings)
        val factory = EqEditSessionFactory(store, profiles)
        val builder = PlaybackDspBuilder(settings, store, ReverbPresetStore(settings))

        suspend fun playedBands(routeKey: String) =
            builder.build(song = null, profile = profiles.resolveActive(routeKey))
    }

    private suspend fun env(bindWiredTo: String?, eqGlobalOn: Boolean = true): Env {
        val e = Env(MapSettings(mapOf("eq.enabled" to eqGlobalOn.toString())))
        e.store.saveLibrary(listOf(EqPreset.flat(), userPreset))
        val wired = e.profiles.resolve(OutputProfile.KEY_WIRED)
        e.profiles.upsert(wired.copy(eqPresetId = bindWiredTo))
        return e
    }

    @Test
    fun `unbound profile edits the global working set`() = runTest {
        val e = env(bindWiredTo = null)
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        assertThat(session.target).isEqualTo(EqEditTarget.Global)

        session.push(session.snapshot.copy(preampDb = -2f, bands = edited))

        assertThat(e.store.getWorking().bands).isEqualTo(edited)
        assertThat(e.store.getById("hd650")).isEqualTo(userPreset)
        val config = e.playedBands(OutputProfile.KEY_WIRED)
        assertThat(config.eqPreampDb).isEqualTo(-2f)
        assertThat(config.eqBands.single().gainDb).isEqualTo(-5f)
    }

    @Test
    fun `bound user preset is edited in place and stays audible with the global toggle off`() = runTest {
        val e = env(bindWiredTo = "hd650", eqGlobalOn = false)
        val workingBefore = e.store.getWorking()
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        assertThat(session.target).isInstanceOf(EqEditTarget.BoundPreset::class.java)
        assertThat(session.snapshot.bands).isEqualTo(userPreset.bands)

        session.push(session.snapshot.copy(preampDb = -1f, bands = edited))

        val stored = e.store.getById("hd650")!!
        assertThat(stored.name).isEqualTo("HD 650")
        assertThat(stored.bands).isEqualTo(edited)
        assertThat(e.store.getWorking()).isEqualTo(workingBefore)
        val config = e.playedBands(OutputProfile.KEY_WIRED)
        assertThat(config.eqEnabled).isTrue()
        assertThat(config.eqPreampDb).isEqualTo(-1f)
        assertThat(config.eqBands.single().freqHz).isEqualTo(8000f)
    }

    @Test
    fun `binding by name resolves to the preset id`() = runTest {
        val e = env(bindWiredTo = "HD 650")
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        val t = session.target as EqEditTarget.BoundPreset
        assertThat(t.presetId).isEqualTo("hd650")
        session.push(session.snapshot.copy(bands = edited))
        assertThat(e.store.getLibrary().count { it.name == "HD 650" }).isEqualTo(1)
        assertThat(e.store.getById("hd650")!!.bands).isEqualTo(edited)
    }

    @Test
    fun `dangling binding falls back to global like playback`() = runTest {
        val e = env(bindWiredTo = "deleted-preset")
        assertThat(e.factory.open(OutputProfile.KEY_WIRED).target).isEqualTo(EqEditTarget.Global)
    }

    @Test
    fun `bound built-in forks to a Custom preset on the first real change and is audible`() = runTest {
        val e = env(bindWiredTo = "flat")
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        assertThat(session.target).isInstanceOf(EqEditTarget.BoundBuiltIn::class.java)

        // No-op push (same sound as the built-in) does not fork.
        session.push(session.snapshot)
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).eqPresetId).isEqualTo("flat")

        session.push(session.snapshot.copy(bands = edited))

        val customId = EqEditSessionFactory.customIdFor(e.profiles.resolve(OutputProfile.KEY_WIRED))
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).eqPresetId).isEqualTo(customId)
        val custom = e.store.getById(customId)!!
        assertThat(custom.builtIn).isFalse()
        assertThat(custom.name).startsWith("Custom")
        assertThat(e.store.getById("flat")!!.bands).isEmpty()
        assertThat(session.target).isInstanceOf(EqEditTarget.BoundPreset::class.java)
        assertThat(e.playedBands(OutputProfile.KEY_WIRED).eqBands.single().gainDb).isEqualTo(-5f)

        // Later edits keep writing the fork.
        session.push(session.snapshot.copy(bands = edited.map { it.copy(gainDb = -2f) }))
        assertThat(e.store.getById(customId)!!.bands.single().gainDb).isEqualTo(-2f)
    }

    @Test
    fun `revert undoes a built-in fork`() = runTest {
        val e = env(bindWiredTo = "flat")
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        session.push(session.snapshot.copy(bands = edited))
        session.revert()
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).eqPresetId).isEqualTo("flat")
        assertThat(e.store.getLibrary().none { it.id.startsWith("custom-") }).isTrue()
        assertThat(session.target).isInstanceOf(EqEditTarget.BoundBuiltIn::class.java)
        assertThat(e.playedBands(OutputProfile.KEY_WIRED).eqBands).isEmpty()
    }

    @Test
    fun `a fork never overwrites or deletes an existing preset with the same id`() = runTest {
        val e = env(bindWiredTo = "flat")
        val wiredId = EqEditSessionFactory.customIdFor(e.profiles.resolve(OutputProfile.KEY_WIRED))
        val existing = EqPreset(id = wiredId, name = "Older custom", preampDb = -6f, bands = edited)
        e.store.upsert(existing)
        e.profiles.upsert(e.profiles.resolve(OutputProfile.KEY_USB).copy(eqPresetId = wiredId))

        val session = e.factory.open(OutputProfile.KEY_WIRED)
        session.push(session.snapshot.copy(preampDb = -1f))
        val forkId = e.profiles.resolve(OutputProfile.KEY_WIRED).eqPresetId!!
        assertThat(forkId).isEqualTo("$wiredId-2")
        assertThat(e.store.getById(wiredId)).isEqualTo(existing)

        session.revert()
        assertThat(e.store.getById(wiredId)).isEqualTo(existing)
        assertThat(e.store.getById(forkId)).isNull()
        assertThat(e.profiles.resolve(OutputProfile.KEY_USB).eqPresetId).isEqualTo(wiredId)
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).eqPresetId).isEqualTo("flat")
    }

    @Test
    fun `revert to a saved point keeps the fork`() = runTest {
        val e = env(bindWiredTo = "flat")
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        val saved = session.snapshot.copy(bands = edited)
        session.push(saved)
        session.push(saved.copy(preampDb = -9f))
        session.revert(to = saved)
        val customId = e.profiles.resolve(OutputProfile.KEY_WIRED).eqPresetId!!
        assertThat(customId).startsWith("custom-")
        assertThat(e.store.getById(customId)!!.preampDb).isEqualTo(0f)
        assertThat(e.store.getById(customId)!!.bands).isEqualTo(edited)
    }

    @Test
    fun `revert restores the entry snapshot of a bound preset`() = runTest {
        val e = env(bindWiredTo = "hd650")
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        session.push(session.snapshot.copy(preampDb = 2f, bands = edited))
        session.revert()
        val stored = e.store.getById("hd650")!!
        assertThat(stored.bands).isEqualTo(userPreset.bands)
        assertThat(stored.preampDb).isEqualTo(-4f)
    }

    @Test
    fun `pushed drafts are clamped to the R12-01 ranges`() = runTest {
        val e = env(bindWiredTo = null)
        val session = e.factory.open(OutputProfile.KEY_WIRED)
        val wild = List(20) { EqBandSpec(freqHz = 99_000f, gainDb = 40f, q = 50f) }
        session.push(session.snapshot.copy(preampDb = 12f, bands = wild))
        val w = e.store.getWorking()
        assertThat(w.preampDb).isEqualTo(EqLimits.MAX_PREAMP_DB)
        assertThat(w.bands).hasSize(EqLimits.MAX_BANDS)
        assertThat(w.bands.first().freqHz).isEqualTo(EqLimits.MAX_FREQ_HZ)
        assertThat(w.bands.first().gainDb).isEqualTo(EqLimits.MAX_GAIN_DB)
        assertThat(w.bands.first().q).isEqualTo(EqLimits.MAX_Q)
    }

    @Test
    fun `pure resolution covers unbound, user and built-in bindings`() {
        val lib = listOf(EqPreset.flat(), userPreset)
        val p = OutputProfile("USB", "USB DAC")
        assertThat(EqEditSessionFactory.resolveTarget(null, lib).first).isEqualTo(EqEditTarget.Global)
        assertThat(EqEditSessionFactory.resolveTarget(p, lib).first).isEqualTo(EqEditTarget.Global)
        assertThat(EqEditSessionFactory.resolveTarget(p.copy(eqPresetId = " "), lib).first)
            .isEqualTo(EqEditTarget.Global)
        assertThat(EqEditSessionFactory.resolveTarget(p.copy(eqPresetId = "HD650"), lib).first)
            .isInstanceOf(EqEditTarget.BoundPreset::class.java)
        assertThat(EqEditSessionFactory.resolveTarget(p.copy(eqPresetId = "flat"), lib).first)
            .isInstanceOf(EqEditTarget.BoundBuiltIn::class.java)
        assertThat(EqEditSessionFactory.customIdFor(OutputProfile("bt:AA:BB", "Car"))).isEqualTo("custom-bt-aa-bb")
    }
}
