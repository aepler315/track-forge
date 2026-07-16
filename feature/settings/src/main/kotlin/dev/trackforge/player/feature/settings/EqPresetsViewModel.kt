package dev.trackforge.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.eq.AutoEqImporter
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.model.EqPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class EqPresetsUiState(
    val library: List<EqPreset> = emptyList(),
    val workingName: String = "Working",
    val showAutoEq: Boolean = false,
    val showWseq: Boolean = false,
    val exportText: String? = null,
    val message: String? = null,
)

@HiltViewModel
class EqPresetsViewModel @Inject constructor(
    private val store: EqPresetStore,
) : ViewModel() {

    private val showAutoEq = MutableStateFlow(false)
    private val showWseq = MutableStateFlow(false)
    private val exportText = MutableStateFlow<String?>(null)
    private val message = MutableStateFlow<String?>(null)

    val uiState: StateFlow<EqPresetsUiState> = combine(
        store.observeLibrary(),
        store.observeWorking(),
        showAutoEq,
        showWseq,
        exportText,
    ) { library, working, autoEq, wseq, export ->
        EqPresetsUiState(
            library = library,
            workingName = working.name,
            showAutoEq = autoEq,
            showWseq = wseq,
            exportText = export,
            message = message.value,
        )
    }.combine(message) { state, msg ->
        state.copy(message = msg)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EqPresetsUiState())

    fun showAutoEqDialog(show: Boolean) {
        showAutoEq.value = show
        if (!show) message.value = null
    }

    fun showWseqDialog(show: Boolean) {
        showWseq.value = show
        if (!show) message.value = null
    }

    fun clearMessage() {
        message.value = null
    }

    fun clearExport() {
        exportText.value = null
    }

    fun loadIntoWorking(id: String) {
        viewModelScope.launch {
            if (store.loadIntoWorking(id)) {
                message.value = "Loaded into band editor"
            } else {
                message.value = "Preset not found"
            }
        }
    }

    fun saveWorkingAs(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            message.value = "Enter a name"
            return
        }
        viewModelScope.launch {
            val working = store.getWorking()
            val preset = working.copy(
                id = UUID.randomUUID().toString(),
                name = trimmed,
                builtIn = false,
            )
            store.upsert(preset)
            message.value = "Saved “$trimmed”"
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            val p = store.getById(id)
            if (p?.builtIn == true && p.id == "flat") {
                message.value = "Cannot delete the Flat preset"
                return@launch
            }
            store.remove(id)
        }
    }

    fun importAutoEq(text: String, name: String) {
        val result = AutoEqImporter.parse(text, name.ifBlank { "AutoEq import" })
        if (result.parsedFilters == 0 && result.preset.preampDb == 0f) {
            message.value = result.warnings.firstOrNull() ?: "Nothing parsed"
            return
        }
        viewModelScope.launch {
            store.upsert(result.preset)
            store.saveWorking(result.preset.copy(id = "working", builtIn = false))
            showAutoEq.value = false
            message.value = "Imported ${result.parsedFilters} filters" +
                (if (result.warnings.isNotEmpty()) " (${result.warnings.size} warnings)" else "")
        }
    }

    fun importWseq(text: String) {
        val preset = store.importWseq(text)
        if (preset == null) {
            message.value = "Could not parse .wseq JSON"
            return
        }
        viewModelScope.launch {
            val withId = if (preset.id.isBlank()) {
                preset.copy(id = UUID.randomUUID().toString())
            } else {
                preset
            }
            store.upsert(withId.copy(builtIn = false))
            store.saveWorking(withId.copy(id = "working", builtIn = false))
            showWseq.value = false
            message.value = "Imported “${withId.name}”"
        }
    }

    fun exportPreset(id: String) {
        viewModelScope.launch {
            val p = store.getById(id) ?: return@launch
            exportText.value = store.exportWseq(p)
        }
    }
}
