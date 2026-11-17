package dev.trackforge.player.feature.settings

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.eq.ReverbEditSessionFactory
import dev.trackforge.player.core.data.eq.ReverbEditTarget
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.model.ReverbPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** §19.5 reverb live preview + Revert, §12 [R12-22] write target, through the real stores (BN-164). */
@OptIn(ExperimentalCoroutinesApi::class)
class ReverbEditorControllerTest {

    // An explicit cutoff: the store migrates a legacy (dampingHz = null) payload on read.
    private val userPreset = ReverbPreset(id = "my-room", name = "My room", decaySec = 0.8f, wet = 0.2f, dampingHz = 6_000f)

    private class Env(val settings: CountingSettings) {
        val store = ReverbPresetStore(settings)
        val profiles = OutputProfileStore(settings)
        val factory = ReverbEditSessionFactory(store, profiles)
    }

    private suspend fun env(bindWiredTo: String?): Env {
        val e = Env(CountingSettings())
        e.store.saveLibrary(ReverbPreset.builtins() + userPreset)
        e.profiles.upsert(e.profiles.resolve(OutputProfile.KEY_WIRED).copy(reverbPresetId = bindWiredTo))
        e.settings.writes.clear()
        return e
    }

    private fun TestScope.settle() {
        advanceTimeBy(1_000)
        runCurrent()
    }

    private suspend fun TestScope.controller(e: Env): ReverbEditorController =
        ReverbEditorController(backgroundScope, e.factory.open(OutputProfile.KEY_WIRED), throttleMs = 50)

    @Test
    fun `opening the editor writes nothing`() = runTest {
        val e = env(bindWiredTo = null)
        controller(e)
        settle()
        assertThat(e.settings.writes).isEmpty()
    }

    @Test
    fun `edits go live to the global working params when unbound`() = runTest {
        val e = env(bindWiredTo = null)
        val c = controller(e)
        runCurrent()
        c.mutate { m -> m.edit { it.copy(decaySec = 2.5f) } }
        settle()
        assertThat(e.store.getWorking().decaySec).isEqualTo(2.5f)
        assertThat(c.model.value.dirty).isTrue()
    }

    @Test
    fun `size and damping cutoff edits, a loaded preset's values and Revert all carry through`() = runTest {
        val e = env(bindWiredTo = null)
        val entry = e.store.getWorking()
        val c = controller(e)
        runCurrent()
        c.mutate { m -> m.edit { it.copy(size = 1.4f, dampingHz = 3_000f) } }
        settle()
        assertThat(e.store.getWorking().size).isEqualTo(1.4f)
        assertThat(e.store.getWorking().dampingHz).isEqualTo(3_000f)
        assertThat(c.model.value.dirty).isTrue()

        val hall = e.store.getById("hall")!!
        c.mutate { it.loadSound(hall) }
        settle()
        assertThat(e.store.getWorking().size).isEqualTo(hall.size)
        assertThat(e.store.getWorking().dampingHz).isEqualTo(hall.dampingHz)

        c.revert().join()
        settle()
        assertThat(e.store.getWorking().size).isEqualTo(entry.size)
        assertThat(e.store.getWorking().effectiveDampingHz).isEqualTo(entry.effectiveDampingHz)
        assertThat(c.model.value.dirty).isFalse()
    }

    @Test
    fun `edits go live to the bound user preset (R12-22)`() = runTest {
        val e = env(bindWiredTo = "my-room")
        val workingBefore = e.store.getWorking()
        val c = controller(e)
        runCurrent()
        assertThat(c.target.value).isInstanceOf(ReverbEditTarget.BoundPreset::class.java)
        c.mutate { m -> m.edit { it.copy(wet = 0.6f) } }
        settle()
        assertThat(e.store.getById("my-room")!!.wet).isEqualTo(0.6f)
        assertThat(e.store.getWorking()).isEqualTo(workingBefore)
    }

    @Test
    fun `a slider burst is throttled and the last value always lands`() = runTest {
        val e = env(bindWiredTo = null)
        val c = controller(e)
        runCurrent()
        for (i in 1..40) {
            c.mutate { m -> m.edit { it.copy(preDelayMs = i * 2f) } }
            advanceTimeBy(5)
        }
        settle()
        val writes = e.settings.writes.count { it == ReverbPresetStore.WORKING_KEY }
        assertThat(writes).isAtMost(6)
        assertThat(writes).isAtLeast(2)
        assertThat(e.store.getWorking().preDelayMs).isEqualTo(80f)
    }

    @Test
    fun `loading a library preset takes its sound but keeps the target`() = runTest {
        val e = env(bindWiredTo = "my-room")
        val c = controller(e)
        runCurrent()
        val hall = e.store.getById("hall")!!
        c.mutate { it.loadSound(hall) }
        settle()
        val stored = e.store.getById("my-room")!!
        assertThat(stored.name).isEqualTo("My room")
        assertThat(stored.decaySec).isEqualTo(hall.decaySec)
        assertThat(stored.wet).isEqualTo(hall.wet)
        assertThat(e.store.getById("hall")).isEqualTo(hall)
    }

    @Test
    fun `revert restores the entry state and save moves the revert point`() = runTest {
        val e = env(bindWiredTo = "my-room")
        val c = controller(e)
        runCurrent()
        c.mutate { m -> m.edit { it.copy(decaySec = 5f) } }
        settle()
        c.revert()
        settle()
        assertThat(c.model.value.dirty).isFalse()
        assertThat(e.store.getById("my-room")).isEqualTo(userPreset)

        c.mutate { m -> m.edit { it.copy(decaySec = 3f) } }
        c.save()
        settle()
        c.mutate { m -> m.edit { it.copy(decaySec = 7f) } }
        settle()
        c.revert()
        settle()
        assertThat(e.store.getById("my-room")!!.decaySec).isEqualTo(3f)
    }

    @Test
    fun `closing lands an edit the throttle was still holding back`() = runTest {
        val e = env(bindWiredTo = null)
        val vmScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val c = ReverbEditorController(vmScope, e.factory.open(OutputProfile.KEY_WIRED), 50, backgroundScope)
        runCurrent()
        c.mutate { m -> m.edit { it.copy(wet = 0.3f) } }
        runCurrent()
        c.mutate { m -> m.edit { it.copy(wet = 0.7f) } }
        advanceTimeBy(5)
        runCurrent()
        assertThat(e.store.getWorking().wet).isEqualTo(0.3f)

        vmScope.cancel()
        c.close()
        settle()
        assertThat(e.store.getWorking().wet).isEqualTo(0.7f)
    }

    @Test
    fun `bound built-in forks on the first edit and revert unforks`() = runTest {
        val e = env(bindWiredTo = "plate")
        val c = controller(e)
        runCurrent()
        // The Damping slider sets the Hz cutoff; legacy 0–1 damping is inaudible once a cutoff is set.
        c.mutate { m -> m.edit { it.copy(dampingHz = 2_000f) } }
        settle()
        assertThat(c.target.value).isInstanceOf(ReverbEditTarget.BoundPreset::class.java)
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).reverbPresetId).startsWith("custom-reverb-")

        c.revert()
        settle()
        assertThat(c.target.value).isInstanceOf(ReverbEditTarget.BoundBuiltIn::class.java)
        assertThat(e.profiles.resolve(OutputProfile.KEY_WIRED).reverbPresetId).isEqualTo("plate")
    }

    @Test
    fun `target labels name where edits go`() {
        assertThat(ReverbEditorViewModel.describe(ReverbEditTarget.Global, globalOn = false)).contains("off")
        val p = OutputProfile(deviceKey = OutputProfile.KEY_WIRED, displayName = "Wired")
        assertThat(ReverbEditorViewModel.describe(ReverbEditTarget.BoundPreset("x", "Mine", p))).contains("“Mine”")
        assertThat(ReverbEditorViewModel.describe(ReverbEditTarget.BoundBuiltIn("hall", "Hall", p))).contains("Custom")
    }
}
