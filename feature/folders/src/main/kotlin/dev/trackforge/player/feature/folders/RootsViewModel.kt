package dev.trackforge.player.feature.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.privacy.PrivacyState
import dev.trackforge.player.core.data.privacy.RevealToggleResult
import dev.trackforge.player.core.data.scan.ScanMode
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.data.scan.ScanTrigger
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RootsViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val scanScheduler: ScanScheduler,
    private val privacy: PrivacyController,
) : ViewModel() {

    /** Music roots list: removed roots (R5-21 Remove, BN-066) are hidden; disabled ones stay listed. */
    val roots: StateFlow<List<Root>> = libraryRepository.observeRoots()
        .map { roots -> roots.filterNot { it.removed } }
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
            scanScheduler.scan(ScanMode.QUICK, ScanTrigger.USER)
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

    /** §5 R5-21: soft-disable; rows, rules and user data are kept and come back on re-add. */
    fun removeRoot(rootId: Long) {
        viewModelScope.launch { libraryRepository.removeRoot(rootId) }
    }

    /**
     * §5 R5-06 re-pick for an Access lost / Unmounted root: [treeUri] already has a persisted
     * grant. Rebinds the existing row and rescans so files rebind by relPath (songIds kept).
     */
    fun repickRoot(rootId: Long, treeUri: String) {
        viewModelScope.launch {
            if (libraryRepository.rebindRoot(rootId, treeUri)) {
                scanScheduler.scan(ScanMode.QUICK, ScanTrigger.USER)
            }
        }
    }

    fun rescan() {
        scanScheduler.scan(ScanMode.QUICK, ScanTrigger.USER)
    }

    private fun persist(next: List<Root>, rescan: Boolean) {
        if (next == roots.value) return
        viewModelScope.launch {
            next.forEach { libraryRepository.addRoot(it) }
            if (rescan) scanScheduler.scan(ScanMode.QUICK, ScanTrigger.USER)
        }
    }
}
