package dev.trackforge.player.core.data.eq

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class EqPresetStoreTest {

    @Test
    fun `empty library seeds Flat preset`() = runTest {
        val store = EqPresetStore(FakeSettings())
        val list = store.getLibrary()
        assertThat(list.map { it.id }).contains("flat")
    }

    @Test
    fun `wseq round-trip preserves bands`() = runTest {
        val store = EqPresetStore(FakeSettings())
        val original = EqPreset(
            id = "hd600",
            name = "HD 600",
            preampDb = -6.4f,
            bands = listOf(
                EqBandSpec(type = "Peak", freqHz = 105f, gainDb = -3.3f, q = 0.7f),
            ),
        )
        val json = store.exportWseq(original)
        val back = store.importWseq(json)
        assertThat(back).isNotNull()
        assertThat(back!!.name).isEqualTo("HD 600")
        assertThat(back.preampDb).isWithin(0.01f).of(-6.4f)
        assertThat(back.bands).hasSize(1)
        assertThat(back.bands[0].freqHz).isWithin(0.1f).of(105f)
    }

    @Test
    fun `getById resolves name or id`() = runTest {
        val store = EqPresetStore(FakeSettings())
        store.upsert(EqPreset(id = "abc", name = "Bass boost", preampDb = -2f))
        assertThat(store.getById("abc")?.name).isEqualTo("Bass boost")
        assertThat(store.getById("Bass boost")?.id).isEqualTo("abc")
    }

    @Test
    fun `loadIntoWorking copies preset into working key`() = runTest {
        val store = EqPresetStore(FakeSettings())
        store.upsert(
            EqPreset(
                id = "x",
                name = "X",
                bands = listOf(EqBandSpec(gainDb = 3f)),
            ),
        )
        assertThat(store.loadIntoWorking("x")).isTrue()
        val working = store.getWorking()
        assertThat(working.bands[0].gainDb).isWithin(0.01f).of(3f)
        assertThat(working.id).isEqualTo("working")
    }

    private class FakeSettings : SettingsRepository {
        private val map = mutableMapOf<String, String>()
        private val flows = mutableMapOf<String, MutableStateFlow<String>>()

        override fun observeValue(key: String): Flow<String> {
            return flows.getOrPut(key) { MutableStateFlow(map[key] ?: "") }
        }

        override suspend fun setValue(key: String, value: String) {
            map[key] = value
            flows.getOrPut(key) { MutableStateFlow(value) }.value = value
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
}
