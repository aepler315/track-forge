package dev.trackforge.player.core.model

import kotlinx.serialization.Serializable

/**
 * Per-output DSP / routing profile (§4 `output_profiles`, §12 R12-17..R12-24, §19.4).
 *
 * [deviceKey] is one of SPEAKER, WIRED, USB, BT_DEFAULT, `bt:<mac>` for a named Bluetooth
 * device, or `btname:<type>:<productName>` when the MAC is not readable. Profiles are
 * auto-applied when the active audio route changes.
 *
 * Profiles carry no volume (R12-18): per-device volume is `DeviceRule.volumePercent`.
 */
@Serializable
data class OutputProfile(
    val deviceKey: String,
    val displayName: String,
    /** Bound EQ preset id; null = follow the global §19.5 Equalizer toggle/working set. */
    val eqPresetId: String? = null,
    /** Bound reverb preset id; null = follow the global §19.5 Reverb toggle/working set. */
    val reverbPresetId: String? = null,
    /** Added on top of song RG preamp when this route is active. */
    val rgPreampOffsetDb: Float = 0f,
    /** -1 = full left, 0 = center, +1 = full right. */
    val balance: Float = 0f,
    /** Stereo width: 0 = mono mid, 1 = normal, 2 = exaggerated sides. */
    val width: Float = 1f,
    val mono: Boolean = false,
    /** Limiter On/Off override; null = follow the global `audio.limiter` toggle (R12-21). */
    val limiterOn: Boolean? = null,
    /** Forced output sample rate in Hz; null = global policy (R12-23). */
    val sampleRateOverride: Int? = null,
    /**
     * Payload schema marker. Legacy (v1) payloads have no marker; writes set [SCHEMA].
     * Needed because a legacy `limiterOn: true` (non-null default) must migrate to null
     * while an explicit v2 `true` must be kept.
     */
    val schema: Int? = null,
) {
    /** True when every field follows global / is neutral (R12-20 neutral profile). */
    val isNeutral: Boolean
        get() = eqPresetId == null && reverbPresetId == null && rgPreampOffsetDb == 0f &&
            balance == 0f && width == 1f && !mono && limiterOn == null && sampleRateOverride == null

    companion object {
        const val SCHEMA = 2

        const val KEY_SPEAKER = "SPEAKER"
        const val KEY_WIRED = "WIRED"
        const val KEY_USB = "USB"

        /** Shared neutral profile for never-seen Bluetooth devices (R12-20, BN-023). */
        const val KEY_BT_DEFAULT = "BT_DEFAULT"

        const val BT_PREFIX = "bt:"
        const val BT_NAME_PREFIX = "btname:"

        /** Built-in keys that are always present and cannot be deleted. */
        val BUILT_IN_KEYS: Set<String> = setOf(KEY_SPEAKER, KEY_WIRED, KEY_USB, KEY_BT_DEFAULT)

        fun bluetoothKey(address: String): String =
            BT_PREFIX + address.lowercase().replace(":", "")

        /**
         * §4 key for a Bluetooth device whose MAC is not readable (BLUETOOTH_CONNECT denied or
         * OEM hides it): `btname:<type>:<normalized product name>`.
         */
        fun bluetoothNameKey(type: String, productName: String?): String {
            val name = productName.orEmpty().trim().lowercase()
                .replace(Regex("\\s+"), "-")
                .filter { it.isLetterOrDigit() || it == '-' || it == '_' }
                .ifBlank { "unknown" }
            return "$BT_NAME_PREFIX${type.lowercase()}:$name"
        }

        fun isBluetoothKey(deviceKey: String): Boolean =
            deviceKey.startsWith(BT_PREFIX, ignoreCase = true) ||
                deviceKey.startsWith(BT_NAME_PREFIX, ignoreCase = true) ||
                deviceKey.equals(KEY_BT_DEFAULT, ignoreCase = true)

        fun isBuiltInKey(deviceKey: String): Boolean = deviceKey.uppercase() in BUILT_IN_KEYS

        fun defaults(): List<OutputProfile> = listOf(
            OutputProfile(KEY_SPEAKER, "Phone speaker", schema = SCHEMA),
            OutputProfile(KEY_WIRED, "Wired headset", schema = SCHEMA),
            OutputProfile(KEY_USB, "USB DAC / headset", schema = SCHEMA),
            OutputProfile(KEY_BT_DEFAULT, "Bluetooth (default)", schema = SCHEMA),
        )
    }
}
