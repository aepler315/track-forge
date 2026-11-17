package dev.trackforge.player.feature.settings

import dev.trackforge.player.core.data.maintenance.AppLogController
import dev.trackforge.player.core.data.maintenance.DatabaseMaintenance
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.common.StemSilenceEstimator
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.privacy.PrivacyState
import dev.trackforge.player.core.data.privacy.RevealToggleResult
import dev.trackforge.player.core.data.scan.ScanMode
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.data.scan.ScanTrigger
import dev.trackforge.player.core.data.scan.StemSilenceAudit
import dev.trackforge.player.core.data.waveform.WaveformRepository
import dev.trackforge.player.core.settings.SettingDefinition
import dev.trackforge.player.core.settings.SettingsRegistry
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.core.settings.SettingsSearch
import dev.trackforge.player.core.settings.SettingsSection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class SettingRowState(
    val definition: SettingDefinition,
    val value: String,
)

data class SettingsUiState(
    val query: String = "",
    val searchHits: List<SettingRowState> = emptyList(),
    val sections: List<SettingsSection> = SettingsSection.ordered,
    val openSection: SettingsSection? = null,
    val sectionRows: List<SettingRowState> = emptyList(),
    /** Registry key of a custom EDITOR screen currently open (e.g. audio.outputProfiles). */
    val openEditorKey: String? = null,
    /** One-shot status line for ACTION settings (e.g. stem silence scan). */
    val actionMessage: String? = null,
    /** Registry key to scroll to and flash in the open section (search jump, §19 root). */
    val highlightKey: String? = null,
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val stemSilenceAudit: StemSilenceAudit,
    private val waveformRepository: WaveformRepository,
    private val privacy: PrivacyController,
    private val scanScheduler: ScanScheduler,
    private val databaseMaintenance: DatabaseMaintenance,
    private val appLog: AppLogController,
) : ViewModel() {

    /** Raw stored value of [key], for editors that render a stored payload (§19.15 flags). */
    fun observeValue(key: String): Flow<String> = settingsRepository.observeValue(key)

    /** §19.15 Export logs (BN-266): the redacted log text the screen shares. */
    fun logExportText(appVersion: String): String = appLog.exportText(appVersion)

    val privacyState: StateFlow<PrivacyState> = privacy.state

    fun toggleReveal(): RevealToggleResult = privacy.toggleReveal()

    fun confirmReveal() = privacy.reveal()

    private val query = MutableStateFlow("")
    private val openSection = MutableStateFlow<SettingsSection?>(null)
    private val openEditorKey = MutableStateFlow<String?>(null)
    private val actionMessage = MutableStateFlow<String?>(null)
    private val highlightKey = MutableStateFlow<String?>(null)

    private val searchHits: StateFlow<List<SettingRowState>> = query
        .debounce(120)
        .flatMapLatest { q ->
            if (q.isBlank()) {
                flowOf(emptyList())
            } else {
                val hits = SettingsSearch.search(q)
                if (hits.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    combine(hits.map { hit ->
                        settingsRepository.observeValue(hit.definition.key).map { value ->
                            SettingRowState(hit.definition, value)
                        }
                    }) { rows -> rows.toList() }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val sectionRows: StateFlow<List<SettingRowState>> = openSection
        .flatMapLatest { section ->
            if (section == null) {
                flowOf(emptyList())
            } else {
                val defs = SettingsRegistry.forSection(section)
                if (defs.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    combine(defs.map { def ->
                        settingsRepository.observeValue(def.key).map { value ->
                            SettingRowState(def, value)
                        }
                    }) { rows -> rows.toList() }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val uiState: StateFlow<SettingsUiState> = combine(
        query,
        searchHits,
        openSection,
        sectionRows,
        openEditorKey,
    ) { q, hits, section, rows, editorKey ->
        SettingsUiState(
            query = q,
            searchHits = hits,
            sections = SettingsSection.ordered,
            openSection = section,
            sectionRows = rows,
            openEditorKey = editorKey,
        )
    }.combine(actionMessage) { state, msg ->
        state.copy(actionMessage = msg)
    }.combine(highlightKey) { state, key ->
        state.copy(highlightKey = key)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun onQueryChange(value: String) {
        query.value = value
        if (value.isNotBlank()) {
            openSection.value = null
            openEditorKey.value = null
        }
    }

    /** Opens [section]; with [highlightKey] the section scrolls to and flashes that row. */
    fun openSection(section: SettingsSection, highlightKey: String? = null) {
        openSection.value = section
        openEditorKey.value = null
        this.highlightKey.value = highlightKey
        query.value = ""
    }

    /** Search-hit tap: jump to the setting's section and highlight it. */
    fun openSearchHit(definition: SettingDefinition) = openSection(definition.section, definition.key)

    fun clearHighlight() {
        highlightKey.value = null
    }

    fun closeSection() {
        openSection.value = null
        highlightKey.value = null
    }

    fun openEditor(key: String) {
        openEditorKey.value = key
    }

    fun closeEditor() {
        openEditorKey.value = null
    }

    fun setValue(key: String, value: String) {
        viewModelScope.launch { settingsRepository.setValue(key, value) }
    }

    fun onAction(key: String) {
        when (key) {
            "library.stemSilenceScan" -> viewModelScope.launch {
                actionMessage.value = "Scanning stems…"
                try {
                    val result = stemSilenceAudit.scanAllAndWriteLogs()
                    actionMessage.value =
                        "Stem silence: ${result.entries} files, " +
                            "est. ${StemSilenceEstimator.formatBytes(result.totalEstimatedSavingsBytes)} " +
                            "reclaimable (${result.logsWritten} log(s) written under Stems roots)."
                } catch (t: Throwable) {
                    Timber.e(t, "Stem silence scan failed")
                    actionMessage.value = "Stem silence scan failed: ${t.message}"
                }
            }
            "library.quickRescan" -> {
                scanScheduler.scan(ScanMode.QUICK, ScanTrigger.USER)
                actionMessage.value = "Quick rescan started."
            }
            "library.fullRescan" -> {
                // §19.1: re-reads every tag; runs as a foreground (dataSync) worker (R5-14).
                scanScheduler.scan(ScanMode.FULL, ScanTrigger.USER)
                actionMessage.value = "Full library rescan started."
            }
            "advanced.clearWaveformCache" -> viewModelScope.launch {
                waveformRepository.clearCache()
                actionMessage.value = "Waveform cache cleared."
            }
            // §19.15 Verify & vacuum DB (BN-266).
            "advanced.vacuumDb" -> viewModelScope.launch {
                actionMessage.value = "Checking the database…"
                actionMessage.value = try {
                    databaseMaintenance.verifyAndVacuum().message
                } catch (t: Throwable) {
                    Timber.e(t, "Verify & vacuum failed")
                    "Verify & vacuum failed: ${t.message}"
                }
            }
            else -> {
                actionMessage.value = "This action is not available in this version."
            }
        }
    }

    fun clearActionMessage() {
        actionMessage.value = null
    }
}
