package dev.trackforge.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val instrumentalSuffixes: List<String> = emptyList(),
    val stemsSuffixes: List<String> = emptyList(),
    val lenientIgnoreLeadingTrackNumbers: Boolean = false,
    val respectNoMedia: Boolean = true,
    val ignorePatterns: List<String> = emptyList(),
    val minimumDurationFilterEnabled: Boolean = false,
    val minimumDurationSeconds: Int = 0,
    val statsCountThresholdPercent: Int = 50,
    val statsCountThresholdMinutes: Int = 4,
)

/** Thin M2 checkpoint: the §19.1 scanner-rules registry is editable from the Settings tab. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private data class ScannerRules(
        val instrumentalSuffixes: List<String>,
        val stemsSuffixes: List<String>,
        val lenientIgnoreLeadingTrackNumbers: Boolean,
        val respectNoMedia: Boolean,
        val ignorePatterns: List<String>,
    )

    private data class DurationAndStats(
        val minimumDurationFilterEnabled: Boolean,
        val minimumDurationSeconds: Int,
        val statsCountThresholdPercent: Int,
        val statsCountThresholdMinutes: Int,
    )

    private val scannerRules = combine(
        settingsRepository.instrumentalSuffixes,
        settingsRepository.stemsSuffixes,
        settingsRepository.lenientIgnoreLeadingTrackNumbers,
        settingsRepository.respectNoMedia,
        settingsRepository.ignorePatterns,
    ) { instrumental, stems, lenient, respectNoMedia, ignorePatterns ->
        ScannerRules(instrumental, stems, lenient, respectNoMedia, ignorePatterns)
    }

    private val durationAndStats = combine(
        settingsRepository.minimumDurationFilterEnabled,
        settingsRepository.minimumDurationSeconds,
        settingsRepository.statsCountThresholdPercent,
        settingsRepository.statsCountThresholdMinutes,
    ) { filterEnabled, seconds, percent, minutes ->
        DurationAndStats(filterEnabled, seconds, percent, minutes)
    }

    val uiState: StateFlow<SettingsUiState> = combine(scannerRules, durationAndStats) { rules, duration ->
        SettingsUiState(
            instrumentalSuffixes = rules.instrumentalSuffixes,
            stemsSuffixes = rules.stemsSuffixes,
            lenientIgnoreLeadingTrackNumbers = rules.lenientIgnoreLeadingTrackNumbers,
            respectNoMedia = rules.respectNoMedia,
            ignorePatterns = rules.ignorePatterns,
            minimumDurationFilterEnabled = duration.minimumDurationFilterEnabled,
            minimumDurationSeconds = duration.minimumDurationSeconds,
            statsCountThresholdPercent = duration.statsCountThresholdPercent,
            statsCountThresholdMinutes = duration.statsCountThresholdMinutes,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setInstrumentalSuffixes(value: List<String>) =
        viewModelScope.launch { settingsRepository.setInstrumentalSuffixes(value) }

    fun setStemsSuffixes(value: List<String>) =
        viewModelScope.launch { settingsRepository.setStemsSuffixes(value) }

    fun setLenientIgnoreLeadingTrackNumbers(value: Boolean) =
        viewModelScope.launch { settingsRepository.setLenientIgnoreLeadingTrackNumbers(value) }

    fun setRespectNoMedia(value: Boolean) =
        viewModelScope.launch { settingsRepository.setRespectNoMedia(value) }

    fun setIgnorePatterns(value: List<String>) =
        viewModelScope.launch { settingsRepository.setIgnorePatterns(value) }

    fun setMinimumDurationFilterEnabled(value: Boolean) =
        viewModelScope.launch { settingsRepository.setMinimumDurationFilterEnabled(value) }

    fun setMinimumDurationSeconds(value: Int) =
        viewModelScope.launch { settingsRepository.setMinimumDurationSeconds(value) }

    fun setStatsCountThresholdPercent(value: Int) =
        viewModelScope.launch { settingsRepository.setStatsCountThresholdPercent(value) }

    fun setStatsCountThresholdMinutes(value: Int) =
        viewModelScope.launch { settingsRepository.setStatsCountThresholdMinutes(value) }
}
