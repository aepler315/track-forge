package dev.trackforge.player.core.model

import kotlinx.serialization.Serializable

/**
 * Per-output DSP / routing profile (§4 / §12 / §19.4).
 *
 * [deviceKey] is one of WIRED, SPEAKER, USB, or `bt:<mac>` for a named Bluetooth device.
 * Profiles are auto-applied when the active audio route changes.
 */
@Serializable
data class OutputProfile(
    val deviceKey: String,
    val displayName: String,
    /** Optional EQ preset id (settings / future Room); null = no forced EQ. */
    val eqPresetId: String? = null,
    val reverbPresetId: String? = null,
    /** Optional absolute stream volume 0..1; null = leave system volume. */
    val volumePreset: Float? = null,
    /** Added on top of song RG preamp when this route is active. */
    val rgPreampOffsetDb: Float = 0f,
    /** -1 = full left, 0 = center, +1 = full right. */
    val balance: Float = 0f,
    /** Stereo width: 0 = mono mid, 1 = normal, 2 = exaggerated sides. */
    val width: Float = 1f,
    val mono: Boolean = false,
    val limiterOn: Boolean = true,
    /** Forced output sample rate in Hz; null = match-source policy. */
    val sampleRateOverride: Int? = null,
) {
    companion object {
        const val KEY_SPEAKER = "SPEAKER"
        const val KEY_WIRED = "WIRED"
        const val KEY_USB = "USB"

        fun bluetoothKey(address: String): String =
            "bt:" + address.lowercase().replace(":", "")

        fun defaults(): List<OutputProfile> = listOf(
            OutputProfile(KEY_SPEAKER, "Phone speaker"),
            OutputProfile(KEY_WIRED, "Wired headset"),
            OutputProfile(KEY_USB, "USB DAC / headset"),
        )
    }
}
