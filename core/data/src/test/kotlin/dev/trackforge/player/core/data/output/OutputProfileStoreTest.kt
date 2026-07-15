package dev.trackforge.player.core.data.output

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class OutputProfileStoreTest {

    @Test
    fun `empty settings seeds SPEAKER WIRED USB defaults`() = runTest {
        val store = OutputProfileStore(FakeSettings())
        val list = store.getProfiles()
        assertThat(list.map { it.deviceKey }).containsAtLeast(
            OutputProfile.KEY_SPEAKER,
            OutputProfile.KEY_WIRED,
            OutputProfile.KEY_USB,
        )
    }

    @Test
    fun `resolve prefers exact bluetooth key then any bt`() = runTest {
        val settings = FakeSettings()
        val store = OutputProfileStore(settings)
        store.upsert(
            OutputProfile(
                deviceKey = OutputProfile.bluetoothKey("AA:BB:CC:DD:EE:FF"),
                displayName = "Sony WH",
                balance = 0.2f,
            ),
        )
        val exact = store.resolve(OutputProfile.bluetoothKey("AA:BB:CC:DD:EE:FF"))
        assertThat(exact.displayName).isEqualTo("Sony WH")
        assertThat(exact.balance).isEqualTo(0.2f)

        val other = store.resolve(OutputProfile.bluetoothKey("11:22:33:44:55:66"))
        // Falls back to the only BT profile we have.
        assertThat(other.displayName).isEqualTo("Sony WH")
    }

    @Test
    fun `resolve falls back to SPEAKER`() = runTest {
        val store = OutputProfileStore(FakeSettings())
        val p = store.resolve("UNKNOWN_DEVICE")
        assertThat(p.deviceKey).isEqualTo(OutputProfile.KEY_SPEAKER)
    }

    @Test
    fun `remove deletes bluetooth but not built-ins`() = runTest {
        val store = OutputProfileStore(FakeSettings())
        val btKey = OutputProfile.bluetoothKey("AA:BB:CC:DD:EE:FF")
        store.upsert(OutputProfile(deviceKey = btKey, displayName = "BT"))
        assertThat(store.getProfiles().any { it.deviceKey == btKey }).isTrue()

        store.remove(btKey)
        assertThat(store.getProfiles().none { it.deviceKey.equals(btKey, true) }).isTrue()

        store.remove(OutputProfile.KEY_SPEAKER)
        assertThat(store.getProfiles().any { it.deviceKey == OutputProfile.KEY_SPEAKER }).isTrue()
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
