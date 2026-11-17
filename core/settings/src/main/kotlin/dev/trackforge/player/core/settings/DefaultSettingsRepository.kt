package dev.trackforge.player.core.settings

import dev.trackforge.player.core.database.dao.SettingsDao
import dev.trackforge.player.core.model.SettingEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultSettingsRepository @Inject constructor(
    private val settingsDao: SettingsDao,
) : SettingsRepository {

    override fun observeValue(key: String): Flow<String> {
        // R19-06: a setting removed by an amendment is ignored on read.
        if (SettingsRegistry.isRemoved(key)) return flowOf("")
        val def = SettingsRegistry.get(key)
        // R4-15 / R19-04: secrets never come from the settings table (read them from the
        // SecretStore); a session-only row (R19.13-01) is never persisted.
        if (def?.secret == true) return flowOf("")
        if (def?.sessionOnly == true) return flowOf(def.defaultValue)
        val default = def?.defaultValue ?: SettingsRegistry.internalDefaults[key].orEmpty()
        return settingsDao.observe(key).map { entry ->
            val raw = entry?.value ?: return@map default
            def?.migrateValue(raw) ?: raw
        }
    }

    override suspend fun setValue(key: String, value: String) {
        if (SettingsRegistry.isRemoved(key)) return
        val def = SettingsRegistry.get(key)
        // R4-15: a secret is never written to the settings table; R19.13-01: session-only.
        if (def?.secret == true || def?.sessionOnly == true) return
        val sanitized = def?.let { SettingsSanitizer.sanitize(it, value) } ?: value
        settingsDao.upsert(SettingEntry(key, sanitized))
    }

    override suspend fun purgeRemovedKeys() {
        // SettingsDao has no delete (P1 schema); blanking the row erases the value, and reads of
        // removed keys are already ignored. Untouched when nothing is stored, so no table churn.
        for (key in SettingsRegistry.purgeOnUpgrade) {
            val stored = settingsDao.observe(key).first()?.value ?: continue
            if (stored.isNotEmpty()) settingsDao.upsert(SettingEntry(key, ""))
        }
    }

    override suspend fun legacySecretValues(): Map<String, String> = buildMap {
        for (key in SettingsRegistry.secretKeys) {
            val stored = settingsDao.observe(key).first()?.value ?: continue
            if (stored.isNotEmpty()) put(key, stored)
        }
    }

    override suspend fun eraseLegacySecret(key: String) {
        require(SettingsRegistry.isSecret(key)) { "not a secret key: $key" }
        // SettingsDao has no delete (A1 owns the DAO): blanking erases the value, BN-451.
        val stored = settingsDao.observe(key).first()?.value ?: return
        if (stored.isNotEmpty()) settingsDao.upsert(SettingEntry(key, ""))
    }

    override val instrumentalSuffixes: Flow<List<String>> =
        stringListSetting(SettingsKeys.INSTRUMENTAL_SUFFIXES)

    override val stemsSuffixes: Flow<List<String>> =
        stringListSetting(SettingsKeys.STEMS_SUFFIXES)

    override val lenientIgnoreLeadingTrackNumbers: Flow<Boolean> =
        booleanSetting(SettingsKeys.LENIENT_IGNORE_LEADING_TRACK_NUMBERS)

    override val respectNoMedia: Flow<Boolean> =
        booleanSetting(SettingsKeys.RESPECT_NOMEDIA)

    override val ignorePatterns: Flow<List<String>> =
        stringListSetting(SettingsKeys.IGNORE_PATTERNS)

    override val minimumDurationFilterEnabled: Flow<Boolean> =
        booleanSetting(SettingsKeys.MINIMUM_DURATION_FILTER_ENABLED)

    override val minimumDurationSeconds: Flow<Int> =
        intSetting(SettingsKeys.MINIMUM_DURATION_SECONDS)

    override val preferCueSplit: Flow<Boolean> =
        booleanSetting(SettingsKeys.PREFER_CUE_SPLIT)

    override val hideCueSource: Flow<Boolean> =
        booleanSetting(SettingsKeys.HIDE_CUE_SOURCE)

    override val statsCountThresholdPercent: Flow<Int> =
        intSetting(SettingsKeys.STATS_COUNT_THRESHOLD_PERCENT)

    override val statsCountThresholdMinutes: Flow<Int> =
        intSetting(SettingsKeys.STATS_COUNT_THRESHOLD_MINUTES)

    override suspend fun setInstrumentalSuffixes(value: List<String>) =
        putStringList(SettingsKeys.INSTRUMENTAL_SUFFIXES, value)

    override suspend fun setStemsSuffixes(value: List<String>) =
        putStringList(SettingsKeys.STEMS_SUFFIXES, value)

    override suspend fun setLenientIgnoreLeadingTrackNumbers(value: Boolean) =
        setValue(SettingsKeys.LENIENT_IGNORE_LEADING_TRACK_NUMBERS, value.toString())

    override suspend fun setRespectNoMedia(value: Boolean) =
        setValue(SettingsKeys.RESPECT_NOMEDIA, value.toString())

    override suspend fun setIgnorePatterns(value: List<String>) =
        putStringList(SettingsKeys.IGNORE_PATTERNS, value)

    override suspend fun setMinimumDurationFilterEnabled(value: Boolean) =
        setValue(SettingsKeys.MINIMUM_DURATION_FILTER_ENABLED, value.toString())

    override suspend fun setMinimumDurationSeconds(value: Int) =
        setValue(SettingsKeys.MINIMUM_DURATION_SECONDS, value.toString())

    override suspend fun setPreferCueSplit(value: Boolean) =
        setValue(SettingsKeys.PREFER_CUE_SPLIT, value.toString())

    override suspend fun setHideCueSource(value: Boolean) =
        setValue(SettingsKeys.HIDE_CUE_SOURCE, value.toString())

    override suspend fun setStatsCountThresholdPercent(value: Int) =
        setValue(SettingsKeys.STATS_COUNT_THRESHOLD_PERCENT, value.toString())

    override suspend fun setStatsCountThresholdMinutes(value: Int) =
        setValue(SettingsKeys.STATS_COUNT_THRESHOLD_MINUTES, value.toString())

    private fun stringListSetting(key: String): Flow<List<String>> {
        val defaultJson = SettingsRegistry.require(key).defaultValue
        val defaultList = decodeStringList(defaultJson)
        return settingsDao.observe(key).map { entry ->
            entry?.value?.let { decodeStringList(it) } ?: defaultList
        }
    }

    private fun booleanSetting(key: String): Flow<Boolean> {
        val default = SettingsRegistry.require(key).defaultValue.toBooleanStrict()
        return settingsDao.observe(key).map { it?.value?.toBooleanStrictOrNull() ?: default }
    }

    private fun intSetting(key: String): Flow<Int> {
        val default = SettingsRegistry.require(key).defaultValue.toInt()
        return settingsDao.observe(key).map { it?.value?.toIntOrNull() ?: default }
    }

    private suspend fun putStringList(key: String, value: List<String>) {
        setValue(key, Json.encodeToString(ListSerializer(String.serializer()), value))
    }

    private fun decodeStringList(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            Json.decodeFromString(ListSerializer(String.serializer()), raw)
        }.getOrElse {
            // Tolerate comma-separated drafts from the simple list editor UI.
            raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        }
    }
}
