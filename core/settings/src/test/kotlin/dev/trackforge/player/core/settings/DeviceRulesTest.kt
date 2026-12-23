package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class DeviceRulesTest {

    @Test
    fun `blank falls back to Wired and USB`() {
        val rules = DeviceRules.parse("")
        assertThat(rules.map { it.deviceKey }).containsExactly(DeviceRules.WIRED, DeviceRules.USB).inOrder()
        assertThat(rules[0].autoResume).isTrue()
        assertThat(rules[0].autoplay).isFalse()
        assertThat(rules[0].startSource).isEqualTo(DeviceRules.SOURCE_LAST_CONTEXT)
        assertThat(rules[0].connectDelayMs).isEqualTo(0)
        assertThat(rules[0].volumePercent).isNull()
        assertThat(rules[0].startPlaylistId).isNull()
        assertThat(rules[0].cdmAssociationId).isNull()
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
                startPlaylistId = 7,
                connectDelayMs = 99_000,
                volumePercent = 140,
                profileKey = "  ",
            ),
        )
        assertThat(next.map { it.deviceKey }).containsAtLeast(DeviceRules.WIRED, DeviceRules.USB, "bt:aabbccddeeff")
        val bt = DeviceRules.ruleFor(next, "bt:aabbccddeeff")
        assertThat(bt.startSource).isEqualTo(DeviceRules.SOURCE_LAST_CONTEXT)
        // A playlist id only belongs to Start source = Playlist.
        assertThat(bt.startPlaylistId).isNull()
        assertThat(bt.connectDelayMs).isEqualTo(5_000)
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
    fun `round-trip encode parse keeps the new section 4 fields`() {
        val original = DeviceRules.upsert(
            DeviceRules.defaults(),
            DeviceRule(
                deviceKey = "USB",
                displayName = "USB",
                autoplay = true,
                connectDelayMs = 2_500,
                startSource = DeviceRules.SOURCE_PLAYLIST,
                startPlaylistId = 42,
                cdmAssociationId = 9,
            ),
        )
        val back = DeviceRules.parse(DeviceRules.encode(original))
        val usb = DeviceRules.ruleFor(back, "USB")
        assertThat(usb.autoplay).isTrue()
        assertThat(usb.connectDelayMs).isEqualTo(2_500)
        assertThat(usb.startPlaylistId).isEqualTo(42)
        assertThat(usb.cdmAssociationId).isEqualTo(9)
    }

    /** §4 [R4-14]: the payload carries a version; writes always use the current one. */
    @Test
    fun `encoded payload is a versioned envelope with section 4 field names`() {
        val encoded = DeviceRules.encode(listOf(DeviceRule("WIRED", "Wired", connectDelayMs = 1_000)))
        val root = Json.parseToJsonElement(encoded).jsonObject
        assertThat(root["version"]!!.jsonPrimitive.int).isEqualTo(DeviceRules.VERSION)
        val wired = root["rules"]!!.jsonArray.first().jsonObject
        assertThat(wired.keys).contains("connectDelayMs")
        assertThat(wired.keys).doesNotContain("delaySec")
        assertThat(DeviceRules.versionOf(encoded)).isEqualTo(2)
    }

    /** §4 [R4-14] migrateFrom: the M1 bare list with `delaySec` reads as v1 and moves to ms. */
    @Test
    fun `v1 bare list migrates delaySec to connectDelayMs`() {
        val v1 = """[{"deviceKey":"bt:aa","displayName":"Car","autoplay":true,"delaySec":3},""" +
            """{"deviceKey":"WIRED","displayName":"Wired","delaySec":0}]"""
        assertThat(DeviceRules.versionOf(v1)).isEqualTo(1)
        val rules = DeviceRules.parse(v1)
        val car = DeviceRules.ruleFor(rules, "bt:aa")
        assertThat(car.connectDelayMs).isEqualTo(3_000)
        assertThat(car.autoplay).isTrue()
        assertThat(DeviceRules.versionOf(DeviceRules.encode(rules))).isEqualTo(DeviceRules.VERSION)
        assertThat(DeviceRules.ruleFor(DeviceRules.parse(DeviceRules.encode(rules)), "bt:aa").connectDelayMs)
            .isEqualTo(3_000)
    }

    @Test
    fun `v1 map keyed by device key migrates too and clamps out-of-range delays`() {
        val v1 = """{"USB":{"deviceKey":"USB","displayName":"DAC","delaySec":9}}"""
        val usb = DeviceRules.ruleFor(DeviceRules.parse(v1), "USB")
        assertThat(usb.displayName).isEqualTo("DAC")
        assertThat(usb.connectDelayMs).isEqualTo(5_000)
    }

    @Test
    fun `a payload from a newer version is not guessed at`() {
        val v99 = """{"version":99,"rules":[{"deviceKey":"USB","displayName":"X","autoplay":true}]}"""
        assertThat(DeviceRules.ruleFor(DeviceRules.parse(v99), "USB").autoplay).isFalse()
    }
}
