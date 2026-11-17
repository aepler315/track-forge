package dev.trackforge.player.feature.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.folders.FolderRules
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.scan.ScanMode
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.data.scan.ScanTrigger
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.TagMaskField
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FolderRulesUiState(
    val rows: List<FolderRules.Row> = emptyList(),
    val editing: Folder? = null,
)

@HiltViewModel
class FolderRulesViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val privacy: PrivacyController,
    private val scanScheduler: ScanScheduler,
) : ViewModel() {

    /** Null = expand forest roots; a concrete set means the user has toggled. */
    private val expandedIds = MutableStateFlow<Set<Long>?>(null)
    private val editingId = MutableStateFlow<Long?>(null)

    val uiState: StateFlow<FolderRulesUiState> = combine(
        library.observeAllFolders(),
        privacy.state,
        expandedIds,
        editingId,
    ) { folders, privacyState, expanded, editId ->
        val visible = PrivacyFilter.visibleFolders(folders, privacyState.revealed)
        val open = expanded ?: FolderRules.defaultExpandedIds(visible)
        FolderRulesUiState(
            rows = FolderRules.visibleRows(visible, open),
            editing = visible.firstOrNull { it.id == editId },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FolderRulesUiState())

    fun toggleExpanded(folderId: Long) {
        val current = expandedIds.value
            ?: uiState.value.rows.filter { it.depth == 0 }.map { it.folder.id }.toSet()
        expandedIds.value = if (folderId in current) current - folderId else current + folderId
    }

    fun openRules(folderId: Long) {
        editingId.value = folderId
    }

    fun closeRules() {
        editingId.value = null
    }

    fun setFlag(flag: FolderFlag, on: Boolean) {
        mutate { FolderRules.setFlag(it, flag, on) }
    }

    fun setRecursive(flag: FolderFlag, on: Boolean) {
        mutate { FolderRules.setRecursive(it, flag, on) }
    }

    fun setTagFieldEnabled(field: TagMaskField, enabled: Boolean) {
        mutate(rescan = true) { FolderRules.setTagFieldEnabled(it, field, enabled) }
    }

    private var pendingRescan: Job? = null

    private fun mutate(rescan: Boolean = false, transform: (Folder) -> Folder) {
        val current = uiState.value.editing ?: return
        viewModelScope.launch {
            library.updateFolder(transform(current))
            if (rescan) scheduleFullRescan()
        }
    }

    /**
     * A tag-mask edit changes derived fields of files whose (size, mtime) did not move, so it
     * needs a FULL rescan (a quick scan would skip them). Debounced so a burst of toggles
     * appends one scan, not one per toggle.
     */
    private fun scheduleFullRescan() {
        pendingRescan?.cancel()
        pendingRescan = viewModelScope.launch {
            delay(RESCAN_DEBOUNCE_MS)
            scanScheduler.scan(ScanMode.FULL, ScanTrigger.USER)
        }
    }

    private companion object {
        const val RESCAN_DEBOUNCE_MS = 1_500L
    }
}
