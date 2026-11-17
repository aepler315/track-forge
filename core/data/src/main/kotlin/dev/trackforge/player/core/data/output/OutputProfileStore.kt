package dev.trackforge.player.core.data.output

import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.settings.DeviceRule
import dev.trackforge.player.core.settings.DeviceRules
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * JSON-backed store for the [OutputProfile] list under settings key `audio.outputProfiles`
 * (BN-004: settings JSON, not a Room table).
 *
 * Resolution follows §12 R12-19/R12-20:
 * 1. a `DeviceRule.profileKey` may redirect the route to another device's profile ([resolveActive]);
 * 2. exact deviceKey match;
 * 3. a never-seen Bluetooth device (`bt:`, `btname:`) gets the shared neutral
 *    "Bluetooth (default)" profile — never another device's profile (BN-023);
 * 4. WIRED / USB / SPEAKER built-ins.
 */
@Singleton
class OutputProfileStore @Inject constructor(
    private val settings: SettingsRepository,
) {
    fun observeProfiles(): Flow<List<OutputProfile>> =
        settings.observeValue(KEY).map { raw -> parse(raw) }

    suspend fun getProfiles(): List<OutputProfile> = observeProfiles().first()

    suspend fun saveProfiles(profiles: List<OutputProfile>) {
        val stamped = profiles.map { it.copy(schema = OutputProfile.SCHEMA) }
        settings.setValue(KEY, json.encodeToString(ListSerializer(OutputProfile.serializer()), stamped))
    }

    /** Profile for the physical route [deviceKey] (no device-rule redirection). */
    suspend fun resolve(deviceKey: String): OutputProfile = resolveIn(getProfiles(), deviceKey)

    /**
     * Profile that is active for the route [routeKey]: the route's `DeviceRule.profileKey`
     * binding when set (R12-19), else the route's own profile. Used by every DSP apply path
     * (prepare, route change, live settings re-apply) so they cannot disagree.
     */
    suspend fun resolveActive(routeKey: String): OutputProfile {
        val rules = DeviceRules.parse(settings.observeValue(SettingsKeys.PER_DEVICE_RULES).first())
        return resolveActiveIn(getProfiles(), rules, routeKey)
    }

    suspend fun upsert(profile: OutputProfile) {
        val current = getProfiles().toMutableList()
        val idx = current.indexOfFirst { it.deviceKey.equals(profile.deviceKey, true) }
        if (idx >= 0) current[idx] = profile else current.add(profile)
        saveProfiles(current)
    }

    /**
     * Removes a custom (typically Bluetooth) profile. Built-in keys are not removed —
     * [ensureDefaults] would re-seed them on next read.
     */
    suspend fun remove(deviceKey: String) {
        if (isBuiltInKey(deviceKey)) return
        saveProfiles(getProfiles().filterNot { it.deviceKey.equals(deviceKey, ignoreCase = true) })
    }

    fun isBuiltInKey(deviceKey: String): Boolean = OutputProfile.isBuiltInKey(deviceKey)

    /**
     * One-time v1 → v2 settings migration (§4 R4.1-08, §17, R12-18):
     * - profile `limiterOn: true` (legacy non-null default) → null (follow global);
     * - a non-null `volumePreset` (0..1) → ×100 into the matching device rule's
     *   `volumePercent` when that is null (rule created when absent), then dropped.
     *
     * Idempotent: v2 payloads carry `schema = 2` and are left untouched. Called once at
     * startup (from [OutputRouteController.start]), never from the read path.
     */
    suspend fun migrateLegacyStorage(): Boolean {
        val raw = settings.observeValue(KEY).first()
        val migration = migrateLegacy(raw) ?: return false
        val rulesRaw = settings.observeValue(SettingsKeys.PER_DEVICE_RULES).first()
        val rules = applyVolumeMigration(DeviceRules.parse(rulesRaw), migration)
        if (migration.volumePercentByKey.isNotEmpty()) {
            settings.setValue(SettingsKeys.PER_DEVICE_RULES, DeviceRules.encode(rules))
        }
        saveProfiles(migration.profiles)
        Timber.i(
            "Migrated %d legacy output profiles (%d volume presets moved to device rules)",
            migration.profiles.size,
            migration.volumePercentByKey.size,
        )
        return true
    }

    /** Result of migrating a legacy payload. */
    data class LegacyMigration(
        val profiles: List<OutputProfile>,
        /** deviceKey → 0..100 percent taken from the dropped `volumePreset`. */
        val volumePercentByKey: Map<String, Int>,
    )

    companion object {
        const val KEY = "audio.outputProfiles"

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** Parse a stored payload; tolerant of legacy (schema-less) entries and junk. */
        fun parse(raw: String): List<OutputProfile> {
            if (raw.isBlank() || raw == "null") return OutputProfile.defaults()
            val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
                ?: return OutputProfile.defaults()
            val list = array.mapNotNull { element -> decodeEntry(element as? JsonObject ?: return@mapNotNull null) }
            return ensureDefaults(list)
        }

        /** Null when [raw] holds no legacy entries (nothing to migrate). */
        fun migrateLegacy(raw: String): LegacyMigration? {
            if (raw.isBlank() || raw == "null") return null
            val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return null
            val objects = array.mapNotNull { it as? JsonObject }
            if (objects.none { isLegacy(it) }) return null
            val volumes = linkedMapOf<String, Int>()
            for (obj in objects) {
                if (!isLegacy(obj)) continue
                val key = (obj["deviceKey"] as? JsonPrimitive)?.content ?: continue
                val volume = (obj["volumePreset"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.floatOrNull
                    ?: continue
                volumes[key] = (volume.coerceIn(0f, 1f) * 100f).roundToInt()
            }
            val profiles = objects.mapNotNull { decodeEntry(it) }
            return LegacyMigration(ensureDefaults(profiles), volumes)
        }

        fun applyVolumeMigration(rules: List<DeviceRule>, migration: LegacyMigration): List<DeviceRule> {
            var out = rules
            for ((key, percent) in migration.volumePercentByKey) {
                val existing = out.firstOrNull { it.deviceKey.equals(key, ignoreCase = true) }
                if (existing?.volumePercent != null) continue
                val name = migration.profiles.firstOrNull { it.deviceKey.equals(key, true) }?.displayName ?: key
                val rule = existing?.copy(volumePercent = percent)
                    ?: DeviceRule(deviceKey = key, displayName = name, volumePercent = percent)
                out = DeviceRules.upsert(out, rule)
            }
            return out
        }

        fun resolveIn(profiles: List<OutputProfile>, deviceKey: String): OutputProfile {
            val all = ensureDefaults(profiles)
            all.firstOrNull { it.deviceKey.equals(deviceKey, ignoreCase = true) }?.let { return it }
            val fallbackKey = when {
                OutputProfile.isBluetoothKey(deviceKey) -> OutputProfile.KEY_BT_DEFAULT
                deviceKey.equals(OutputProfile.KEY_WIRED, true) -> OutputProfile.KEY_WIRED
                deviceKey.equals(OutputProfile.KEY_USB, true) -> OutputProfile.KEY_USB
                else -> OutputProfile.KEY_SPEAKER
            }
            return all.firstOrNull { it.deviceKey.equals(fallbackKey, true) }
                ?: OutputProfile.defaults().first { it.deviceKey == fallbackKey }
        }

        fun resolveActiveIn(
            profiles: List<OutputProfile>,
            rules: List<DeviceRule>,
            routeKey: String,
        ): OutputProfile {
            val bound = DeviceRules.ruleFor(rules, routeKey).profileKey?.takeIf { it.isNotBlank() }
            return resolveIn(profiles, bound ?: routeKey)
        }

        private fun isLegacy(obj: JsonObject): Boolean =
            (obj["schema"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull == null

        private fun decodeEntry(obj: JsonObject): OutputProfile? {
            val decoded = runCatching { json.decodeFromJsonElement(OutputProfile.serializer(), obj) }
                .getOrNull() ?: return null
            if (decoded.deviceKey.isBlank()) return null
            if (!isLegacy(obj)) return decoded
            // v1 stored limiterOn non-null with default true: true meant "unset" → follow global.
            val legacyLimiter = (obj["limiterOn"] as? JsonPrimitive)?.booleanOrNull
            return decoded.copy(limiterOn = if (legacyLimiter == false) false else null)
        }

        private fun ensureDefaults(list: List<OutputProfile>): List<OutputProfile> {
            if (list.isEmpty()) return OutputProfile.defaults()
            val keys = list.map { it.deviceKey.uppercase() }.toSet()
            val missing = OutputProfile.defaults().filter { it.deviceKey.uppercase() !in keys }
            return if (missing.isEmpty()) list else list + missing
        }
    }
}
