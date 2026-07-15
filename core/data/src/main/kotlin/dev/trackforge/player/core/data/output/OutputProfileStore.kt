package dev.trackforge.player.core.data.output

import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * JSON-backed store for [OutputProfile] list under settings key `audio.outputProfiles`.
 * Room entity can supersede this later; the apply path only depends on this interface.
 */
@Singleton
class OutputProfileStore @Inject constructor(
    private val settings: SettingsRepository,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun observeProfiles(): Flow<List<OutputProfile>> =
        settings.observeValue(KEY).map { raw -> parse(raw) }

    suspend fun getProfiles(): List<OutputProfile> = observeProfiles().first()

    suspend fun saveProfiles(profiles: List<OutputProfile>) {
        val encoded = json.encodeToString(ListSerializer(OutputProfile.serializer()), profiles)
        settings.setValue(KEY, encoded)
    }

    /**
     * Resolve the best profile for [deviceKey]: exact match, then generic prefix
     * (e.g. any `bt:` falls back to first BT profile), then built-in defaults.
     */
    suspend fun resolve(deviceKey: String): OutputProfile {
        val all = ensureDefaults(getProfiles())
        all.firstOrNull { it.deviceKey.equals(deviceKey, ignoreCase = true) }?.let { return it }
        if (deviceKey.startsWith("bt:", ignoreCase = true)) {
            all.firstOrNull { it.deviceKey.startsWith("bt:", ignoreCase = true) }?.let { return it }
        }
        // Built-in category fallbacks.
        val category = when {
            deviceKey.equals(OutputProfile.KEY_WIRED, true) -> OutputProfile.KEY_WIRED
            deviceKey.equals(OutputProfile.KEY_USB, true) -> OutputProfile.KEY_USB
            else -> OutputProfile.KEY_SPEAKER
        }
        return all.firstOrNull { it.deviceKey.equals(category, true) }
            ?: OutputProfile.defaults().first { it.deviceKey == category }
    }

    suspend fun upsert(profile: OutputProfile) {
        val current = ensureDefaults(getProfiles()).toMutableList()
        val idx = current.indexOfFirst { it.deviceKey.equals(profile.deviceKey, true) }
        if (idx >= 0) current[idx] = profile else current.add(profile)
        saveProfiles(current)
    }

    /**
     * Removes a custom (typically Bluetooth) profile. Built-in SPEAKER / WIRED / USB
     * keys are not removed — [ensureDefaults] would re-seed them on next read.
     */
    suspend fun remove(deviceKey: String) {
        if (isBuiltInKey(deviceKey)) return
        val current = ensureDefaults(getProfiles()).filterNot {
            it.deviceKey.equals(deviceKey, ignoreCase = true)
        }
        saveProfiles(current)
    }

    fun isBuiltInKey(deviceKey: String): Boolean {
        val key = deviceKey.uppercase()
        return key == OutputProfile.KEY_SPEAKER ||
            key == OutputProfile.KEY_WIRED ||
            key == OutputProfile.KEY_USB
    }

    private fun parse(raw: String): List<OutputProfile> {
        if (raw.isBlank() || raw == "null") return OutputProfile.defaults()
        return try {
            val list = json.decodeFromString(ListSerializer(OutputProfile.serializer()), raw)
            ensureDefaults(list)
        } catch (_: Throwable) {
            OutputProfile.defaults()
        }
    }

    private fun ensureDefaults(list: List<OutputProfile>): List<OutputProfile> {
        if (list.isEmpty()) return OutputProfile.defaults()
        val keys = list.map { it.deviceKey.uppercase() }.toSet()
        val missing = OutputProfile.defaults().filter { it.deviceKey.uppercase() !in keys }
        return if (missing.isEmpty()) list else list + missing
    }

    companion object {
        const val KEY = "audio.outputProfiles"
    }
}
