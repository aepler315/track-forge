package dev.trackforge.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.engine.audio.EqBandType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class EqBandEditorUiState(
    val draft: EqPreset = EqPreset(id = "working", name = "Working"),
    val dirty: Boolean = false,
)

@HiltViewModel
class EqBandEditorViewModel @Inject constructor(
    private val store: EqPresetStore,
) : ViewModel() {

    private val draft = MutableStateFlow<EqPreset?>(null)
    private val dirty = MutableStateFlow(false)

    val uiState: StateFlow<EqBandEditorUiState> = combine(
        store.observeWorking(),
        draft,
        dirty,
    ) { working, d, isDirty ->
        EqBandEditorUiState(
            draft = d ?: working,
            dirty = isDirty,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        EqBandEditorUiState(),
    )

    fun update(transform: (EqPreset) -> EqPreset) {
        val current = draft.value ?: uiState.value.draft
        draft.value = transform(current)
        dirty.value = true
    }

    fun updateBand(index: Int, transform: (EqBandSpec) -> EqBandSpec) {
        update { preset ->
            val bands = preset.bands.toMutableList()
            if (index !in bands.indices) return@update preset
            bands[index] = transform(bands[index])
            preset.copy(bands = bands)
        }
    }

    fun addBand() {
        update { preset ->
            if (preset.bands.size >= 16) return@update preset
            preset.copy(
                bands = preset.bands + EqBandSpec(
                    type = "Peak",
                    freqHz = 1000f,
                    gainDb = 0f,
                    q = 1f,
                    enabled = true,
                ),
            )
        }
    }

    fun removeBand(index: Int) {
        update { preset ->
            if (index !in preset.bands.indices) return@update preset
            preset.copy(bands = preset.bands.toMutableList().also { it.removeAt(index) })
        }
    }

    fun resetFlat() {
        draft.value = EqPreset(
            id = "working",
            name = "Working",
            preampDb = 0f,
            bands = EqPresetStore.defaultTenBand(),
        )
        dirty.value = true
    }

    fun save() {
        viewModelScope.launch {
            val p = draft.value ?: uiState.value.draft
            store.saveWorking(
                p.copy(
                    id = "working",
                    preampDb = p.preampDb.coerceIn(-18f, 18f),
                    bands = p.bands.take(16).map { b ->
                        b.copy(
                            freqHz = b.freqHz.coerceIn(10f, 24_000f),
                            gainDb = b.gainDb.coerceIn(-18f, 18f),
                            q = b.q.coerceIn(0.1f, 10f),
                        )
                    },
                ),
            )
            dirty.value = false
            draft.value = null
        }
    }

    fun bandTypes(): List<EqBandType> = EqBandType.entries
}
