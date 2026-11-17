package dev.trackforge.player.core.data.output

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.settings.DeviceRule
import dev.trackforge.player.core.settings.DeviceRules
import dev.trackforge.player.core.settings.SettingsKeys
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class OutputProfileStoreTest {

    @Test
    fun `empty settings seeds SPEAKER WIRED USB and Bluetooth default`() = runTest {
        val store = OutputProfileStore(MapSettings())
        val list = store.getProfiles()
        assertThat(list.map { it.deviceKey }).containsAtLeast(
            OutputProfile.KEY_SPEAKER,
            OutputProfile.KEY_WIRED,
            OutputProfile.KEY_USB,
            OutputProfile.KEY_BT_DEFAULT,
        )
        val bt = list.first { it.deviceKey == OutputProfile.KEY_BT_DEFAULT }
        assertThat(bt.displayName).isEqualTo("Bluetooth (default)")
        assertThat(bt.isNeutral).isTrue()
    }

    @Test
    fun `resolve exact bluetooth key, unknown bluetooth gets neutral default not another device`() = runTest {
        val store = OutputProfileStore(MapSettings())
        val aaaa = OutputProfile.bluetoothKey("AA:BB:CC:DD:EE:FF")
        store.upsert(OutputProfile(deviceKey = aaaa, displayName = "Sony WH", balance = 0.2f, eqPresetId = "eq1"))

        val exact = store.resolve(aaaa)
        assertThat(exact.displayName).isEqualTo("Sony WH")
        assertThat(exact.balance).isEqualTo(0.2f)

        val other = store.resolve(OutputProfile.bluetoothKey("11:22:33:44:55:66"))
        assertThat(other.deviceKey).isEqualTo(OutputProfile.KEY_BT_DEFAULT)
        assertThat(other.eqPresetId).isNull()
        assertThat(other.isNeutral).isTrue()

        val nameKeyed = store.resolve(OutputProfile.bluetoothNameKey("a2dp", "Car Stereo"))
        assertThat(nameKeyed.deviceKey).isEqualTo(OutputProfile.KEY_BT_DEFAULT)
    }

    @Test
    fun `btname keys get their own profile once created`() = runTest {
        val store = OutputProfileStore(MapSettings())
        val key = OutputProfile.bluetoothNameKey("a2dp", "Car Stereo")
        assertThat(key).isEqualTo("btname:a2dp:car-stereo")
        store.upsert(OutputProfile(deviceKey = key, displayName = "Car", mono = true))
        assertThat(store.resolve(key).mono).isTrue()
    }

    @Test
    fun `resolve falls back to SPEAKER`() = runTest {
        val store = OutputProfileStore(MapSettings())
        val p = store.resolve("UNKNOWN_DEVICE")
        assertThat(p.deviceKey).isEqualTo(OutputProfile.KEY_SPEAKER)
    }

    @Test
    fun `resolveActive follows device rule profile binding`() = runTest {
        val settings = MapSettings()
        val store = OutputProfileStore(settings)
        store.upsert(OutputProfile(deviceKey = OutputProfile.KEY_WIRED, displayName = "Wired", mono = true))
        val car = OutputProfile.bluetoothKey("11:22:33:44:55:66")
        settings.setValue(
            SettingsKeys.PER_DEVICE_RULES,
            DeviceRules.encode(listOf(DeviceRule(car, "Car", profileKey = OutputProfile.KEY_WIRED))),
        )

        assertThat(store.resolveActive(car).deviceKey).isEqualTo(OutputProfile.KEY_WIRED)
        assertThat(store.resolve(car).deviceKey).isEqualTo(OutputProfile.KEY_BT_DEFAULT)
        // Unbound route → its own profile.
        assertThat(store.resolveActive(OutputProfile.KEY_USB).deviceKey).isEqualTo(OutputProfile.KEY_USB)
    }

    @Test
    fun `remove deletes bluetooth but not built-ins`() = runTest {
        val store = OutputProfileStore(MapSettings())
        val btKey = OutputProfile.bluetoothKey("AA:BB:CC:DD:EE:FF")
        store.upsert(OutputProfile(deviceKey = btKey, displayName = "BT"))
        assertThat(store.getProfiles().any { it.deviceKey == btKey }).isTrue()

        store.remove(btKey)
        assertThat(store.getProfiles().none { it.deviceKey.equals(btKey, true) }).isTrue()

        store.remove(OutputProfile.KEY_SPEAKER)
        store.remove(OutputProfile.KEY_BT_DEFAULT)
        assertThat(store.getProfiles().map { it.deviceKey })
            .containsAtLeast(OutputProfile.KEY_SPEAKER, OutputProfile.KEY_BT_DEFAULT)
    }

    @Test
    fun `explicit limiter values survive a v2 round trip`() = runTest {
        val store = OutputProfileStore(MapSettings())
        store.upsert(OutputProfile(OutputProfile.KEY_WIRED, "Wired", limiterOn = true))
        store.upsert(OutputProfile(OutputProfile.KEY_USB, "USB", limiterOn = false))
        val list = store.getProfiles()
        assertThat(list.first { it.deviceKey == OutputProfile.KEY_WIRED }.limiterOn).isTrue()
        assertThat(list.first { it.deviceKey == OutputProfile.KEY_USB }.limiterOn).isFalse()
        assertThat(list.first { it.deviceKey == OutputProfile.KEY_SPEAKER }.limiterOn).isNull()
        assertThat(store.migrateLegacyStorage()).isFalse()
    }

    @Test
    fun `legacy payload reads limiter true as follow global and keeps explicit off`() {
        val parsed = OutputProfileStore.parse(LEGACY)
        assertThat(parsed.first { it.deviceKey == "WIRED" }.limiterOn).isNull()
        assertThat(parsed.first { it.deviceKey == "USB" }.limiterOn).isFalse()
    }

    @Test
    fun `legacy migration moves volume preset into device rules and stamps schema`() = runTest {
        val bt = "bt:aabbccddeeff"
        val settings = MapSettings(
            mapOf(
                OutputProfileStore.KEY to LEGACY,
                // USB already has its own percent: the profile preset must not overwrite it.
                SettingsKeys.PER_DEVICE_RULES to DeviceRules.encode(
                    listOf(DeviceRule("USB", "USB", volumePercent = 30)),
                ),
            ),
        )
        val store = OutputProfileStore(settings)

        assertThat(store.migrateLegacyStorage()).isTrue()

        val rules = DeviceRules.parse(settings.raw(SettingsKeys.PER_DEVICE_RULES))
        assertThat(rules.first { it.deviceKey == "WIRED" }.volumePercent).isEqualTo(50)
        assertThat(rules.first { it.deviceKey == "USB" }.volumePercent).isEqualTo(30)
        val btRule = rules.first { it.deviceKey == bt }
        assertThat(btRule.volumePercent).isEqualTo(75)
        assertThat(btRule.displayName).isEqualTo("Sony")

        val stored = settings.raw(OutputProfileStore.KEY)
        assertThat(stored).doesNotContain("volumePreset")
        assertThat(stored).contains("\"schema\":2")
        val profiles = store.getProfiles()
        assertThat(profiles.first { it.deviceKey == "WIRED" }.limiterOn).isNull()
        assertThat(profiles.first { it.deviceKey == "USB" }.limiterOn).isFalse()
        assertThat(profiles.first { it.deviceKey == bt }.balance).isEqualTo(0.5f)

        // Idempotent: a second run finds nothing to migrate.
        assertThat(store.migrateLegacyStorage()).isFalse()
    }

    private companion object {
        /** A v1 payload as encoded with encodeDefaults=true (no schema marker). */
        val LEGACY = """
            [
              {"deviceKey":"SPEAKER","displayName":"Phone speaker","eqPresetId":null,"reverbPresetId":null,
               "volumePreset":null,"rgPreampOffsetDb":0.0,"balance":0.0,"width":1.0,"mono":false,
               "limiterOn":true,"sampleRateOverride":null},
              {"deviceKey":"WIRED","displayName":"Wired headset","volumePreset":0.5,"limiterOn":true},
              {"deviceKey":"USB","displayName":"USB DAC","volumePreset":0.9,"limiterOn":false},
              {"deviceKey":"bt:aabbccddeeff","displayName":"Sony","volumePreset":0.75,"balance":0.5,"limiterOn":true}
            ]
        """.trimIndent()
    }
}
