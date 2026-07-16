package dev.trackforge.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.model.ReverbPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class OutputProfilesUiState(
    val profiles: List<OutputProfile> = emptyList(),
    /** deviceKey currently open in the editor; null = list view. */
    val editingKey: String? = null,
    val draft: OutputProfile? = null,
    val showAddBluetooth: Boolean = false,
    val error: String? = null,
    val eqPresets: List<EqPreset> = emptyList(),
    val reverbPresets: List<ReverbPreset> = emptyList(),
)

@HiltViewModel
class OutputProfilesViewModel @Inject constructor(
    private val store: OutputProfileStore,
    private val eqPresets: EqPresetStore,
    private val reverbPresets: ReverbPresetStore,
) : ViewModel() {

    private val editingKey = MutableStateFlow<String?>(null)
    private val draft = MutableStateFlow<OutputProfile?>(null)
    private val showAddBluetooth = MutableStateFlow(false)
    private val error = MutableStateFlow<String?>(null)

    val uiState: StateFlow<OutputProfilesUiState> = combine(
        store.observeProfiles(),
        editingKey,
        draft,
        showAddBluetooth,
        error,
    ) { profiles, editKey, draftProfile, addBt, err ->
        OutputProfilesUiState(
            profiles = profiles,
            editingKey = editKey,
            draft = draftProfile,
            showAddBluetooth = addBt,
            error = err,
        )
    }.combine(eqPresets.observeLibrary()) { state, library ->
        state.copy(eqPresets = library)
    }.combine(reverbPresets.observeLibrary()) { state, library ->
        state.copy(reverbPresets = library)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OutputProfilesUiState())

    fun openProfile(deviceKey: String) {
        viewModelScope.launch {
            val profile = store.getProfiles()
                .firstOrNull { it.deviceKey.equals(deviceKey, ignoreCase = true) }
                ?: return@launch
            editingKey.value = deviceKey
            draft.value = profile
            error.value = null
        }
    }

    fun closeEditor() {
        editingKey.value = null
        draft.value = null
        error.value = null
    }

    fun updateDraft(transform: (OutputProfile) -> OutputProfile) {
        val current = draft.value ?: return
        draft.value = transform(current)
    }

    fun saveDraft() {
        val profile = draft.value ?: return
        viewModelScope.launch {
            val cleaned = profile.copy(
                displayName = profile.displayName.trim().ifBlank { profile.deviceKey },
                eqPresetId = profile.eqPresetId?.trim()?.ifBlank { null },
                reverbPresetId = profile.reverbPresetId?.trim()?.ifBlank { null },
                volumePreset = profile.volumePreset?.coerceIn(0f, 1f),
                rgPreampOffsetDb = profile.rgPreampOffsetDb.coerceIn(-12f, 12f),
                balance = profile.balance.coerceIn(-1f, 1f),
                width = profile.width.coerceIn(0f, 2f),
                sampleRateOverride = profile.sampleRateOverride?.takeIf { it > 0 },
            )
            store.upsert(cleaned)
            editingKey.value = null
            draft.value = null
        }
    }

    fun deleteProfile(deviceKey: String) {
        if (store.isBuiltInKey(deviceKey)) return
        viewModelScope.launch {
            store.remove(deviceKey)
            if (editingKey.value.equals(deviceKey, ignoreCase = true)) {
                closeEditor()
            }
        }
    }

    fun resetDraftToDefaults() {
        val key = draft.value?.deviceKey ?: return
        val name = draft.value?.displayName ?: key
        draft.value = OutputProfile(deviceKey = key, displayName = name)
    }

    fun showAddBluetooth(show: Boolean) {
        showAddBluetooth.value = show
        if (!show) error.value = null
    }

    /**
     * Creates a Bluetooth profile. [address] may be `AA:BB:…` or already-stripped hex;
     * empty address falls back to a sanitized slug of [displayName].
     */
    fun addBluetoothProfile(displayName: String, address: String) {
        val name = displayName.trim()
        if (name.isBlank()) {
            error.value = "Enter a display name"
            return
        }
        val deviceKey = when {
            address.isNotBlank() -> {
                val digits = address.lowercase().filter { it.isLetterOrDigit() }
                if (digits.length < 4) {
                    error.value = "Bluetooth address looks too short"
                    return
                }
                OutputProfile.bluetoothKey(address)
            }
            else -> {
                val slug = name.lowercase()
                    .filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
                    .trim()
                    .replace(Regex("\\s+"), "-")
                    .take(32)
                if (slug.isBlank()) {
                    error.value = "Could not build a profile key from that name"
                    return
                }
                "bt:$slug"
            }
        }
        viewModelScope.launch {
            val existing = store.getProfiles().any { it.deviceKey.equals(deviceKey, true) }
            if (existing) {
                error.value = "A profile for this device already exists"
                return@launch
            }
            val profile = OutputProfile(deviceKey = deviceKey, displayName = name)
            store.upsert(profile)
            showAddBluetooth.value = false
            error.value = null
            openProfile(deviceKey)
        }
    }

    fun clearError() {
        error.value = null
    }
}
