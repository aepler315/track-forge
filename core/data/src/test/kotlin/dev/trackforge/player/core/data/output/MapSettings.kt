package dev.trackforge.player.core.data.output

import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** In-memory [SettingsRepository] for output-layer tests; unset keys read as "". */
internal class MapSettings(initial: Map<String, String> = emptyMap()) : SettingsRepository {
    private val flows = mutableMapOf<String, MutableStateFlow<String>>()

    init {
        initial.forEach { (k, v) -> flow(k).value = v }
    }

    fun raw(key: String): String = flow(key).value

    private fun flow(key: String) = flows.getOrPut(key) { MutableStateFlow("") }

    override fun observeValue(key: String): Flow<String> = flow(key)

    override suspend fun setValue(key: String, value: String) {
        flow(key).value = value
    }

    override val instrumentalSuffixes: Flow<List<String>> = flowOf(emptyList())
    override val stemsSuffixes: Flow<List<String>> = flowOf(emptyList())
    override val lenientIgnoreLeadingTrackNumbers: Flow<Boolean> = flowOf(false)
    override val respectNoMedia: Flow<Boolean> = flowOf(true)
    override val ignorePatterns: Flow<List<String>> = flowOf(emptyList())
    override val minimumDurationFilterEnabled: Flow<Boolean> = flowOf(false)
    override val minimumDurationSeconds: Flow<Int> = flowOf(0)
    override val preferCueSplit: Flow<Boolean> = flowOf(true)
    override val hideCueSource: Flow<Boolean> = flowOf(true)
    override val statsCountThresholdPercent: Flow<Int> = flowOf(50)
    override val statsCountThresholdMinutes: Flow<Int> = flowOf(4)
    override suspend fun setInstrumentalSuffixes(value: List<String>) = Unit
    override suspend fun setStemsSuffixes(value: List<String>) = Unit
    override suspend fun setLenientIgnoreLeadingTrackNumbers(value: Boolean) = Unit
    override suspend fun setRespectNoMedia(value: Boolean) = Unit
    override suspend fun setIgnorePatterns(value: List<String>) = Unit
    override suspend fun setMinimumDurationFilterEnabled(value: Boolean) = Unit
    override suspend fun setMinimumDurationSeconds(value: Int) = Unit
    override suspend fun setPreferCueSplit(value: Boolean) = Unit
    override suspend fun setHideCueSource(value: Boolean) = Unit
    override suspend fun setStatsCountThresholdPercent(value: Int) = Unit
    override suspend fun setStatsCountThresholdMinutes(value: Int) = Unit
}
