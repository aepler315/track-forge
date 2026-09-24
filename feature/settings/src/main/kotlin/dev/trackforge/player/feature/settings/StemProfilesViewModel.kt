package dev.trackforge.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.model.StemMixRule
import dev.trackforge.player.core.model.StemProfile
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class StemProfilesUiState(
    val profiles: List<StemProfile> = emptyList(),
    val registry: List<StemRegistryEntry> = emptyList(),
    val activeId: Long? = null,
    val editing: StemProfile? = null,
)

@HiltViewModel
class StemProfilesViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val editingId = MutableStateFlow<Long?>(null)

    val uiState: StateFlow<StemProfilesUiState> = combine(
        library.observeStemProfiles(),
        library.observeStemRegistry(),
        settings.observeValue(SettingsKeys.ACTIVE_STEM_PROFILE_ID),
        editingId,
    ) { profiles, registry, active, editing ->
        StemProfilesUiState(
            profiles = profiles,
            registry = registry,
            activeId = active.toLongOrNull(),
            editing = profiles.firstOrNull { it.id == editing },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StemProfilesUiState())

    fun setActive(id: Long?) {
        viewModelScope.launch {
            settings.setValue(SettingsKeys.ACTIVE_STEM_PROFILE_ID, id?.toString().orEmpty())
        }
    }

    fun edit(id: Long?) {
        editingId.value = id
    }

    fun setMute(canonicalName: String, mute: Boolean) {
        val profile = uiState.value.editing ?: return
        val rules = profile.decodedRules().toMutableMap()
        val current = rules[canonicalName] ?: StemMixRule()
        if (mute) {
            rules[canonicalName] = current.copy(mute = true)
        } else {
            val next = current.copy(mute = false)
            if (next.gainDb == 0f && !next.solo) rules.remove(canonicalName) else rules[canonicalName] = next
        }
        viewModelScope.launch {
            library.upsertStemProfile(profile.copy(rules = StemProfile.rulesToJson(rules)))
        }
    }

    fun addProfile(name: String) {
        val trimmed = name.trim().ifBlank { return }
        viewModelScope.launch {
            val id = library.upsertStemProfile(
                StemProfile(name = trimmed, rules = StemProfile.rulesToJson(emptyMap())),
            )
            editingId.value = id
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            if (uiState.value.activeId == id) {
                settings.setValue(SettingsKeys.ACTIVE_STEM_PROFILE_ID, "")
            }
            library.deleteStemProfile(id)
            if (editingId.value == id) editingId.value = null
        }
    }
}
