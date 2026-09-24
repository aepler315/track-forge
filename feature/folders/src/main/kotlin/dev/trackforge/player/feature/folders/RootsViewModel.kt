package dev.trackforge.player.feature.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.privacy.PrivacyState
import dev.trackforge.player.core.data.privacy.RevealToggleResult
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
    private val privacy: PrivacyController,
) : ViewModel() {

    val roots: StateFlow<List<Root>> = libraryRepository.observeRoots()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val privacyState: StateFlow<PrivacyState> = privacy.state

    fun toggleReveal(): RevealToggleResult = privacy.toggleReveal()

    fun confirmReveal() = privacy.reveal()

    /**
     * [treeUri] must already have a persistable permission grant taken by the caller.
     * Type must be MAIN / INSTRUMENTAL / STEMS — stems registered as MAIN flood Songs.
     */
    fun addRoot(treeUri: String, type: RootType) {
        viewModelScope.launch {
            libraryRepository.addRoot(MusicRoots.append(roots.value, treeUri, type))
            scanScheduler.scanNow()
        }
    }

    /** Re-type an existing root (e.g. fix a Stems tree that was added as MAIN). */
    fun setRootType(rootId: Long, type: RootType) {
        persist(MusicRoots.setType(roots.value, rootId, type), rescan = true)
    }

    fun setEnabled(rootId: Long, enabled: Boolean) {
        persist(MusicRoots.setEnabled(roots.value, rootId, enabled), rescan = true)
    }

    fun setWatch(rootId: Long, watch: Boolean) {
        persist(MusicRoots.setWatch(roots.value, rootId, watch), rescan = false)
    }

    fun move(from: Int, to: Int) {
        persist(MusicRoots.move(roots.value, from, to), rescan = true)
    }

    fun removeRoot(rootId: Long) {
        viewModelScope.launch {
            libraryRepository.deleteRoot(rootId)
            scanScheduler.scanNow()
        }
    }

    fun rescan() {
        scanScheduler.scanNow()
    }

    private fun persist(next: List<Root>, rescan: Boolean) {
        if (next == roots.value) return
        viewModelScope.launch {
            next.forEach { libraryRepository.addRoot(it) }
            if (rescan) scanScheduler.scanNow()
        }
    }
}
