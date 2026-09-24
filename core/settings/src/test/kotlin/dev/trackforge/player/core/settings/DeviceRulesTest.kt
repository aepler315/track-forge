package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class DeviceRulesTest {

    @Test
    fun `blank falls back to Wired and USB`() {
        val rules = DeviceRules.parse("")
        assertThat(rules.map { it.deviceKey }).containsExactly(DeviceRules.WIRED, DeviceRules.USB).inOrder()
        assertThat(rules[0].autoResume).isTrue()
        assertThat(rules[0].autoplay).isFalse()
        assertThat(rules[0].startSource).isEqualTo(DeviceRules.SOURCE_LAST_CONTEXT)
        assertThat(rules[0].delaySec).isEqualTo(0)
        assertThat(rules[0].volumePercent).isNull()
    }

    @Test
    fun `garbage json falls back to defaults`() {
        assertThat(DeviceRules.parse("not-json").map { it.deviceKey })
            .containsExactly(DeviceRules.WIRED, DeviceRules.USB)
    }

    @Test
    fun `upsert clamps delay and volume and keeps WIRED USB`() {
        val next = DeviceRules.upsert(
            emptyList(),
            DeviceRule(
                deviceKey = "bt:aabbccddeeff",
                displayName = "WH",
                startSource = "nope",
                delaySec = 99,
                volumePercent = 140,
                profileKey = "  ",
            ),
        )
        assertThat(next.map { it.deviceKey }).containsAtLeast(DeviceRules.WIRED, DeviceRules.USB, "bt:aabbccddeeff")
        val bt = DeviceRules.ruleFor(next, "bt:aabbccddeeff")
        assertThat(bt.startSource).isEqualTo(DeviceRules.SOURCE_LAST_CONTEXT)
        assertThat(bt.delaySec).isEqualTo(5)
        assertThat(bt.volumePercent).isEqualTo(100)
        assertThat(bt.profileKey).isNull()
    }

    @Test
    fun `connect and disconnect ignore speaker as a target`() {
        assertThat(DeviceRules.isConnect("SPEAKER", "WIRED")).isTrue()
        assertThat(DeviceRules.isConnect("WIRED", "WIRED")).isFalse()
        assertThat(DeviceRules.isDisconnect("bt:aa", "SPEAKER")).isTrue()
        assertThat(DeviceRules.isDisconnect("SPEAKER", "WIRED")).isFalse()
        assertThat(DeviceRules.isConnect("bt:aa", "bt:bb")).isTrue()
    }

    @Test
    fun `round-trip encode parse`() {
        val original = DeviceRules.upsert(
            DeviceRules.defaults(),
            DeviceRule(deviceKey = "USB", displayName = "USB", autoplay = true, delaySec = 2),
        )
        val back = DeviceRules.parse(DeviceRules.encode(original))
        assertThat(DeviceRules.ruleFor(back, "USB").autoplay).isTrue()
        assertThat(DeviceRules.ruleFor(back, "USB").delaySec).isEqualTo(2)
    }
}
