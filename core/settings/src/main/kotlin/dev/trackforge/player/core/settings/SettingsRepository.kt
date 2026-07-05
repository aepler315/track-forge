package dev.trackforge.player.core.settings

import kotlinx.coroutines.flow.Flow

/** Typed, reactive access to the settings store (§19.1 scanner-rules subset). */
interface SettingsRepository {
    val instrumentalSuffixes: Flow<List<String>>
    val stemsSuffixes: Flow<List<String>>
    val lenientIgnoreLeadingTrackNumbers: Flow<Boolean>
    val respectNoMedia: Flow<Boolean>
    val ignorePatterns: Flow<List<String>>
    val minimumDurationFilterEnabled: Flow<Boolean>
    val minimumDurationSeconds: Flow<Int>
    val statsCountThresholdPercent: Flow<Int>
    val statsCountThresholdMinutes: Flow<Int>

    suspend fun setInstrumentalSuffixes(value: List<String>)
    suspend fun setStemsSuffixes(value: List<String>)
    suspend fun setLenientIgnoreLeadingTrackNumbers(value: Boolean)
    suspend fun setRespectNoMedia(value: Boolean)
    suspend fun setIgnorePatterns(value: List<String>)
    suspend fun setMinimumDurationFilterEnabled(value: Boolean)
    suspend fun setMinimumDurationSeconds(value: Int)
    suspend fun setStatsCountThresholdPercent(value: Int)
    suspend fun setStatsCountThresholdMinutes(value: Int)
}
