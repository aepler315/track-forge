package dev.trackforge.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.settings.SettingDefinition
import dev.trackforge.player.core.settings.SettingsRegistry
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.core.settings.SettingsSearch
import dev.trackforge.player.core.settings.SettingsSection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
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
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val query = MutableStateFlow("")
    private val openSection = MutableStateFlow<SettingsSection?>(null)
    private val openEditorKey = MutableStateFlow<String?>(null)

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
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun onQueryChange(value: String) {
        query.value = value
        if (value.isNotBlank()) {
            openSection.value = null
            openEditorKey.value = null
        }
    }

    fun openSection(section: SettingsSection) {
        openSection.value = section
        openEditorKey.value = null
        query.value = ""
    }

    fun closeSection() {
        openSection.value = null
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
        // Actions (rescan, backup, clear caches…) wire to real side-effects in later slices.
        // Registry presence + UI affordance are M1; handlers land with their feature owners.
    }
}
