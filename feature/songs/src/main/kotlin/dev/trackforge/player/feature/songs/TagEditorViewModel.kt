package dev.trackforge.player.feature.songs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.common.TagCandidate
import dev.trackforge.player.core.common.TagFields
import dev.trackforge.player.core.data.tags.TagEditor
import dev.trackforge.player.core.data.tags.TagEditorRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class TagEditorUiState(
    val songId: Long = 0,
    val fileName: String = "",
    val fields: TagFields = TagFields(),
    val hasBackup: Boolean = false,
    val candidates: List<TagCandidate> = emptyList(),
    val fetching: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class TagEditorViewModel @Inject constructor(
    private val editor: TagEditorRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TagEditorUiState())
    val uiState: StateFlow<TagEditorUiState> = _uiState.asStateFlow()

    fun load(songId: Long) {
        viewModelScope.launch {
            val song = editor.load(songId) ?: return@launch
            _uiState.value = TagEditorUiState(
                songId = songId,
                fileName = song.fileName,
                fields = TagEditor.fromSong(song),
                hasBackup = editor.hasBackup(songId),
            )
        }
    }

    fun update(fields: TagFields) {
        _uiState.update { it.copy(fields = fields, message = null) }
    }

    fun save() {
        val state = _uiState.value
        if (state.songId == 0L) return
        viewModelScope.launch {
            try {
                editor.save(state.songId, state.fields)
            } catch (e: IOException) {
                // The backup of the original tags could not be written, so nothing was saved.
                _uiState.update { it.copy(message = "Couldn't back up the original tags. Nothing was changed.") }
                return@launch
            }
            _uiState.update {
                it.copy(hasBackup = editor.hasBackup(state.songId), message = "Saved")
            }
        }
    }

    fun restore() {
        val songId = _uiState.value.songId
        if (songId == 0L) return
        viewModelScope.launch {
            if (!editor.restore(songId)) {
                _uiState.update { it.copy(message = "No backup") }
                return@launch
            }
            val song = editor.load(songId) ?: return@launch
            _uiState.update {
                it.copy(fields = TagEditor.fromSong(song), message = "Restored")
            }
        }
    }

    fun fetch() {
        val fields = _uiState.value.fields
        viewModelScope.launch {
            _uiState.update { it.copy(fetching = true, message = null, candidates = emptyList()) }
            val results = runCatching { editor.fetch(fields) }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    fetching = false,
                    candidates = results,
                    message = if (results.isEmpty()) "No matches" else null,
                )
            }
        }
    }

    fun applyCandidate(candidate: TagCandidate) {
        _uiState.update {
            it.copy(fields = candidate.applyTo(it.fields), candidates = emptyList())
        }
    }
}
