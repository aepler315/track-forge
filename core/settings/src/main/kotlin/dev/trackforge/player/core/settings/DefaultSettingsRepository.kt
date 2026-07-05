package dev.trackforge.player.core.settings

import dev.trackforge.player.core.database.dao.SettingsDao
import dev.trackforge.player.core.model.SettingEntry
import kotlinx.coroutines.flow.Flow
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

    override val instrumentalSuffixes: Flow<List<String>> =
        stringListSetting(SettingsKeys.INSTRUMENTAL_SUFFIXES, listOf(" (Instrumental)"))

    override val stemsSuffixes: Flow<List<String>> =
        stringListSetting(SettingsKeys.STEMS_SUFFIXES, listOf(" (Stems)"))

    override val lenientIgnoreLeadingTrackNumbers: Flow<Boolean> =
        booleanSetting(SettingsKeys.LENIENT_IGNORE_LEADING_TRACK_NUMBERS, default = false)

    override val respectNoMedia: Flow<Boolean> =
        booleanSetting(SettingsKeys.RESPECT_NOMEDIA, default = true)

    override val ignorePatterns: Flow<List<String>> =
        stringListSetting(SettingsKeys.IGNORE_PATTERNS, emptyList())

    override val minimumDurationFilterEnabled: Flow<Boolean> =
        booleanSetting(SettingsKeys.MINIMUM_DURATION_FILTER_ENABLED, default = false)

    override val minimumDurationSeconds: Flow<Int> =
        intSetting(SettingsKeys.MINIMUM_DURATION_SECONDS, default = 0)

    override val statsCountThresholdPercent: Flow<Int> =
        intSetting(SettingsKeys.STATS_COUNT_THRESHOLD_PERCENT, default = 50)

    override val statsCountThresholdMinutes: Flow<Int> =
        intSetting(SettingsKeys.STATS_COUNT_THRESHOLD_MINUTES, default = 4)

    override suspend fun setInstrumentalSuffixes(value: List<String>) =
        putStringList(SettingsKeys.INSTRUMENTAL_SUFFIXES, value)

    override suspend fun setStemsSuffixes(value: List<String>) =
        putStringList(SettingsKeys.STEMS_SUFFIXES, value)

    override suspend fun setLenientIgnoreLeadingTrackNumbers(value: Boolean) =
        putBoolean(SettingsKeys.LENIENT_IGNORE_LEADING_TRACK_NUMBERS, value)

    override suspend fun setRespectNoMedia(value: Boolean) =
        putBoolean(SettingsKeys.RESPECT_NOMEDIA, value)

    override suspend fun setIgnorePatterns(value: List<String>) =
        putStringList(SettingsKeys.IGNORE_PATTERNS, value)

    override suspend fun setMinimumDurationFilterEnabled(value: Boolean) =
        putBoolean(SettingsKeys.MINIMUM_DURATION_FILTER_ENABLED, value)

    override suspend fun setMinimumDurationSeconds(value: Int) =
        putInt(SettingsKeys.MINIMUM_DURATION_SECONDS, value)

    override suspend fun setStatsCountThresholdPercent(value: Int) =
        putInt(SettingsKeys.STATS_COUNT_THRESHOLD_PERCENT, value)

    override suspend fun setStatsCountThresholdMinutes(value: Int) =
        putInt(SettingsKeys.STATS_COUNT_THRESHOLD_MINUTES, value)

    private fun stringListSetting(key: String, default: List<String>): Flow<List<String>> =
        settingsDao.observe(key).map { entry ->
            entry?.value?.let { Json.decodeFromString(ListSerializer(String.serializer()), it) } ?: default
        }

    private fun booleanSetting(key: String, default: Boolean): Flow<Boolean> =
        settingsDao.observe(key).map { it?.value?.toBooleanStrictOrNull() ?: default }

    private fun intSetting(key: String, default: Int): Flow<Int> =
        settingsDao.observe(key).map { it?.value?.toIntOrNull() ?: default }

    private suspend fun putStringList(key: String, value: List<String>) {
        settingsDao.upsert(SettingEntry(key, Json.encodeToString(ListSerializer(String.serializer()), value)))
    }

    private suspend fun putBoolean(key: String, value: Boolean) {
        settingsDao.upsert(SettingEntry(key, value.toString()))
    }

    private suspend fun putInt(key: String, value: Int) {
        settingsDao.upsert(SettingEntry(key, value.toString()))
    }
}
