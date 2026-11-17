package dev.trackforge.player.core.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * §17 / §19.12 per-device automation rules. JSON object keyed by device key
 * (`WIRED`, `USB`, `bt:<mac>`). Speaker is not a rule target.
 */
@Serializable
data class DeviceRule(
    val deviceKey: String,
    val displayName: String,
    val autoResume: Boolean = true,
    val autoplay: Boolean = false,
    val startSource: String = DeviceRules.SOURCE_LAST_CONTEXT,
    val profileKey: String? = null,
    /** 0–100 percent of STREAM_MUSIC; null = leave system volume. */
    val volumePercent: Int? = null,
    val delaySec: Int = 0,
)

object DeviceRules {
    private val decoder = Json { ignoreUnknownKeys = true }
    private val encoder = Json { encodeDefaults = true }
    const val KEY = "devices.perDeviceRules"
    const val SOURCE_LAST_CONTEXT = "last_context"
    const val SOURCE_PLAYLIST = "playlist"
    const val SOURCE_SHUFFLE_ALL = "shuffle_all"
    val START_SOURCES = listOf(SOURCE_LAST_CONTEXT, SOURCE_PLAYLIST, SOURCE_SHUFFLE_ALL)

    const val WIRED = "WIRED"
    const val USB = "USB"

    fun defaults(): List<DeviceRule> = listOf(
        DeviceRule(WIRED, "Wired"),
        DeviceRule(USB, "USB"),
    )

    fun parse(raw: String): List<DeviceRule> {
        if (raw.isBlank()) return defaults()
        val parsed = runCatching {
            decoder.decodeFromString<List<DeviceRule>>(raw)
        }.getOrNull() ?: runCatching {
            decoder.decodeFromString<Map<String, DeviceRule>>(raw)
                .values.toList()
        }.getOrNull() ?: return defaults()
        return mergeDefaults(parsed)
    }

    fun encode(rules: List<DeviceRule>): String =
        encoder.encodeToString(mergeDefaults(rules))

    fun ruleFor(rules: List<DeviceRule>, deviceKey: String): DeviceRule {
        rules.firstOrNull { it.deviceKey.equals(deviceKey, ignoreCase = true) }?.let { return it }
        if (deviceKey.startsWith("bt:", ignoreCase = true)) {
            return DeviceRule(deviceKey = deviceKey, displayName = deviceKey)
        }
        val category = when {
            deviceKey.equals(WIRED, true) -> WIRED
            deviceKey.equals(USB, true) -> USB
            else -> return DeviceRule(deviceKey = deviceKey, displayName = deviceKey)
        }
        return rules.firstOrNull { it.deviceKey.equals(category, true) }
            ?: defaults().first { it.deviceKey == category }
    }

    fun upsert(rules: List<DeviceRule>, rule: DeviceRule): List<DeviceRule> {
        val merged = mergeDefaults(rules).toMutableList()
        val idx = merged.indexOfFirst { it.deviceKey.equals(rule.deviceKey, true) }
        val clean = rule.copy(
            startSource = rule.startSource.takeIf { it in START_SOURCES } ?: SOURCE_LAST_CONTEXT,
            delaySec = rule.delaySec.coerceIn(0, 5),
            volumePercent = rule.volumePercent?.coerceIn(0, 100),
            profileKey = rule.profileKey?.takeIf { it.isNotBlank() },
        )
        if (idx >= 0) merged[idx] = clean else merged.add(clean)
        return merged
    }

    fun startSourceLabel(id: String): String = when (id) {
        SOURCE_PLAYLIST -> "Playlist"
        SOURCE_SHUFFLE_ALL -> "Shuffle all"
        else -> "Last context"
    }

    fun isExternal(deviceKey: String): Boolean =
        !deviceKey.equals("SPEAKER", ignoreCase = true)

    fun isConnect(from: String, to: String): Boolean =
        isExternal(to) && from != to

    fun isDisconnect(from: String, to: String): Boolean =
        isExternal(from) && !isExternal(to)

    private fun mergeDefaults(rules: List<DeviceRule>): List<DeviceRule> {
        val byKey = linkedMapOf<String, DeviceRule>()
        for (d in defaults()) byKey[d.deviceKey] = d
        for (r in rules) {
            if (r.deviceKey.isBlank()) continue
            byKey[r.deviceKey] = r.copy(
                startSource = r.startSource.takeIf { it in START_SOURCES } ?: SOURCE_LAST_CONTEXT,
                delaySec = r.delaySec.coerceIn(0, 5),
                volumePercent = r.volumePercent?.coerceIn(0, 100),
                profileKey = r.profileKey?.takeIf { it.isNotBlank() },
            )
        }
        return byKey.values.toList()
    }
}
