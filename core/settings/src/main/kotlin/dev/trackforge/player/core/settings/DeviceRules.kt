package dev.trackforge.player.core.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * §17 / §19.12 per-device automation rule, with the §4 `device_rules` field names.
 * Speaker is not a rule target.
 */
@Serializable
data class DeviceRule(
    val deviceKey: String,
    val displayName: String,
    val autoResume: Boolean = true,
    /** Opt-in connect-autoplay, off by default (§3 M2, owner decision). */
    val autoplay: Boolean = false,
    val startSource: String = DeviceRules.SOURCE_LAST_CONTEXT,
    /** §4 startPlaylistId: the playlist of Start source = Playlist; null otherwise. */
    val startPlaylistId: Long? = null,
    val profileKey: String? = null,
    /** 0–100 percent of STREAM_MUSIC; null = leave system volume. */
    val volumePercent: Int? = null,
    /** §4 connectDelayMs, 0–5000 ms (§19.12 Connect delay 0–5 s). Migrated from v1 `delaySec`. */
    val connectDelayMs: Int = 0,
    /** §4 cdmAssociationId: the CompanionDeviceManager association made for autoplay (R19.12-03). */
    val cdmAssociationId: Int? = null,
) {
    /** Whole seconds of [connectDelayMs], for the seconds slider and the M1 automation controller. */
    val delaySec: Int
        get() = connectDelayMs / 1_000
}

/**
 * §4 [R4-14] versioned `devices.perDeviceRules` payload:
 * `{"version":2,"rules":[DeviceRule, …]}`.
 *
 * Version history (each read migrates forward; writes always use [VERSION]):
 * - v1 (M1): a bare JSON list of rules, or an object keyed by device key, with `delaySec`.
 * - v2 (M2-A4, BN-452): the envelope; `delaySec` × 1000 → `connectDelayMs`; adds
 *   `startPlaylistId` and `cdmAssociationId`.
 *
 * A later migration (D4: `btname:` → `bt:` keys) bumps [VERSION] and adds a step to [migrate].
 */
object DeviceRules {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    const val KEY = "devices.perDeviceRules"
    const val VERSION = 2
    const val MAX_CONNECT_DELAY_MS = 5_000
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
        val root = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return defaults()
        val rules = migrate(root) ?: return defaults()
        val parsed = rules.mapNotNull { el ->
            runCatching { json.decodeFromJsonElement<DeviceRule>(el) }.getOrNull()
        }
        return mergeDefaults(parsed)
    }

    /** Payload version of a stored value: 1 for the bare M1 shapes, null when unreadable. */
    fun versionOf(raw: String): Int? {
        val root = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return null
        return when {
            root is JsonArray -> 1
            root is JsonObject && root["rules"] is JsonArray -> (root["version"] as? JsonPrimitive)?.intOrNull
            root is JsonObject -> 1
            else -> null
        }
    }

    fun encode(rules: List<DeviceRule>): String = buildJsonObject {
        put("version", VERSION)
        put("rules", json.encodeToJsonElement(mergeDefaults(rules)))
    }.toString()

    /**
     * Brings any stored shape up to the current rule objects (field-level JSON). Returns null
     * for a shape it cannot read, including a payload from a newer app version.
     */
    private fun migrate(root: JsonElement): List<JsonObject>? {
        val (version, items) = when {
            root is JsonArray -> 1 to root.filterIsInstance<JsonObject>()
            root is JsonObject && root["rules"] is JsonArray -> {
                val v = (root["version"] as? JsonPrimitive)?.intOrNull ?: return null
                v to (root["rules"] as JsonArray).filterIsInstance<JsonObject>()
            }
            // v1 map keyed by device key.
            root is JsonObject -> 1 to root.values.filterIsInstance<JsonObject>()
            else -> return null
        }
        if (version > VERSION) return null
        var current = items
        if (version < 2) current = current.map(::v1ToV2)
        return current
    }

    private fun v1ToV2(rule: JsonObject): JsonObject {
        if ("connectDelayMs" in rule) return rule
        val sec = (rule["delaySec"] as? JsonPrimitive)?.intOrNull ?: 0
        return JsonObject(rule - "delaySec" + ("connectDelayMs" to JsonPrimitive(sec * 1_000)))
    }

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
        val clean = clean(rule)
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

    private fun clean(r: DeviceRule): DeviceRule {
        val source = r.startSource.takeIf { it in START_SOURCES } ?: SOURCE_LAST_CONTEXT
        return r.copy(
            startSource = source,
            // A playlist id only means something for Start source = Playlist.
            startPlaylistId = r.startPlaylistId.takeIf { source == SOURCE_PLAYLIST },
            connectDelayMs = r.connectDelayMs.coerceIn(0, MAX_CONNECT_DELAY_MS),
            volumePercent = r.volumePercent?.coerceIn(0, 100),
            profileKey = r.profileKey?.takeIf { it.isNotBlank() },
        )
    }

    private fun mergeDefaults(rules: List<DeviceRule>): List<DeviceRule> {
        val byKey = linkedMapOf<String, DeviceRule>()
        for (d in defaults()) byKey[d.deviceKey] = d
        for (r in rules) {
            if (r.deviceKey.isBlank()) continue
            byKey[r.deviceKey] = clean(r)
        }
        return byKey.values.toList()
    }
}
