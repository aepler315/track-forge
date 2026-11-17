package dev.trackforge.player.feature.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.data.scan.ScanMode
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.data.scan.ScanTrigger
import dev.trackforge.player.core.data.setup.SetupSummary
import dev.trackforge.player.core.data.setup.SetupSummaryRepository
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** §18.0 Setup flow (BN-214): roots are added through the same path as the Music folders screen. */
@HiltViewModel
class SetupViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val scanScheduler: ScanScheduler,
    summaryRepository: SetupSummaryRepository,
) : ViewModel() {

    private val _flow = MutableStateFlow(SetupFlow())
    val flow: StateFlow<SetupFlow> = _flow.asStateFlow()

    private val roots: StateFlow<List<Root>> = libraryRepository.observeRoots()
        .map { list -> list.filterNot { it.removed } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val hasMainRoot: StateFlow<Boolean> = roots.map(SetupFlow::hasEnabledMain)
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val summary: StateFlow<SetupSummary> = summaryRepository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SetupSummary())

    /** Latest scan-chain state: entering the scan step must see it, not wait for a change. */
    @Volatile private var lastScanning = false

    init {
        viewModelScope.launch {
            summaryRepository.observe().collect { s ->
                lastScanning = s.scanning
                _flow.update { it.onScanState(s.scanning) }
            }
        }
    }

    /** [treeUri] already carries a persisted read grant (taken by the screen). */
    fun addRoot(treeUri: String, type: RootType) {
        viewModelScope.launch {
            // The same add path as the Music folders screen (RootsViewModel.addRoot).
            val current = libraryRepository.observeRoots().first().filterNot { it.removed }
            libraryRepository.addRoot(MusicRoots.append(current, treeUri, type))
            scanScheduler.scan(ScanMode.QUICK, ScanTrigger.USER)
            _flow.update { if (type == RootType.MAIN) it.onMainAdded() else it.onVariantAdded() }
        }
    }

    fun next() = _flow.update { it.next(hasMainRoot.value).onScanState(lastScanning) }
}
