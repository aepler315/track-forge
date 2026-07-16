package dev.trackforge.player.feature.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RootsViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val scanScheduler: ScanScheduler,
) : ViewModel() {

    val roots: StateFlow<List<Root>> = libraryRepository.observeRoots()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * [treeUri] must already have a persistable permission grant taken by the caller.
     * Type must be MAIN / INSTRUMENTAL / STEMS — stems registered as MAIN flood Songs.
     */
    fun addRoot(treeUri: String, type: RootType) {
        viewModelScope.launch {
            libraryRepository.addRoot(
                Root(type = type, treeUri = treeUri, sortOrder = roots.value.size),
            )
            scanScheduler.scanNow()
        }
    }

    /** Re-type an existing root (e.g. fix a Stems tree that was added as MAIN). */
    fun setRootType(rootId: Long, type: RootType) {
        viewModelScope.launch {
            val current = roots.value.firstOrNull { it.id == rootId } ?: return@launch
            if (current.type == type) return@launch
            libraryRepository.addRoot(current.copy(type = type))
            scanScheduler.scanNow()
        }
    }

    fun rescan() {
        scanScheduler.scanNow()
    }
}
