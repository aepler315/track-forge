package dev.trackforge.player.core.data.eq

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.output.MapSettings
import dev.trackforge.player.core.model.ReverbPreset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.math.pow

/** §12 R12-07 / R12-12 and §4.1 R4.1-08 `reverb.library` payload migration (BN-079). */
class ReverbPresetStoreTest {

    @Test
    fun `legacy damping migrates as 20 kHz times 0_05 to the d`() {
        assertThat(ReverbPreset.legacyDampingToHz(0f)).isEqualTo(20_000f)
        assertThat(ReverbPreset.legacyDampingToHz(1f)).isEqualTo(1_000f)
        assertThat(ReverbPreset.legacyDampingToHz(0.5f)).isWithin(0.5f).of((20_000.0 * 0.05.pow(0.5)).toFloat())
        // Out-of-range legacy values clamp to the 1–20 kHz range.
        assertThat(ReverbPreset.legacyDampingToHz(-1f)).isEqualTo(20_000f)
        assertThat(ReverbPreset.legacyDampingToHz(3f)).isEqualTo(1_000f)
    }

    @Test
    fun `built-ins match the R12-12 table and their legacy damping`() {
        val table = mapOf(
            "room" to (0.5f to 3_900f),
            "studio" to (0.7f to 5_200f),
            "hall" to (1.2f to 6_000f),
            "plate" to (1.0f to 7_000f),
            "cathedral" to (1.5f to 4_500f),
        )
        for (preset in ReverbPreset.builtins()) {
            val (size, hz) = table.getValue(preset.id)
            assertThat(preset.size).isEqualTo(size)
            assertThat(preset.dampingHz).isEqualTo(hz)
            // The table is the migrated value of each preset's legacy damping (to 0.1 kHz).
            assertThat(ReverbPreset.legacyDampingToHz(preset.damping)).isWithin(60f).of(hz)
        }
    }

    @Test
    fun `legacy library and working payloads read migrated and are rewritten once`() = runTest {
        val settings = MapSettings(
            mapOf(
                ReverbPresetStore.LIBRARY_KEY to
                    """[{"id":"mine","name":"Mine","damping":1.0},""" +
                    """{"id":"hall","name":"Hall","damping":0.4,"builtIn":true}]""",
                ReverbPresetStore.WORKING_KEY to """{"id":"working","name":"Working","damping":0.0}""",
            ),
        )
        val store = ReverbPresetStore(settings)

        // Reads already serve physical units before the stored payload is rewritten.
        val mine = store.getById("mine")!!
        assertThat(mine.size).isEqualTo(1f)
        assertThat(mine.dampingHz).isEqualTo(1_000f)
        // A stored built-in copy is replaced by the canonical preset (size 1.2, not 1.0).
        val hall = store.getById("hall")!!
        assertThat(hall).isEqualTo(ReverbPreset.builtins().first { it.id == "hall" })
        assertThat(store.getWorking().dampingHz).isEqualTo(20_000f)

        assertThat(store.migrateLegacyStorage()).isTrue()
        val rawLibrary = settings.observeValue(ReverbPresetStore.LIBRARY_KEY).first()
        assertThat(rawLibrary).contains("\"dampingHz\":1000.0")
        assertThat(rawLibrary).contains("\"size\":1.2")
        assertThat(settings.observeValue(ReverbPresetStore.WORKING_KEY).first()).contains("\"dampingHz\":20000.0")
        assertThat(store.getLibrary().map { it.id }).containsAtLeast("mine", "room", "studio", "hall", "plate", "cathedral")

        // Idempotent.
        assertThat(store.migrateLegacyStorage()).isFalse()
    }

    @Test
    fun `nothing stored means nothing to migrate`() = runTest {
        assertThat(ReverbPresetStore(MapSettings()).migrateLegacyStorage()).isFalse()
    }

    @Test
    fun `a current payload keeps its cutoff and size`() = runTest {
        val settings = MapSettings()
        val store = ReverbPresetStore(settings)
        store.saveWorking(ReverbPreset(id = "working", name = "W", size = 0.4f, dampingHz = 8_000f, damping = 0.9f))
        // dampingHz present: the legacy damping is not consulted and nothing is rewritten.
        assertThat(store.migrateLegacyStorage()).isFalse()
        val working = store.getWorking()
        assertThat(working.size).isEqualTo(0.4f)
        assertThat(working.dampingHz).isEqualTo(8_000f)
    }
}
