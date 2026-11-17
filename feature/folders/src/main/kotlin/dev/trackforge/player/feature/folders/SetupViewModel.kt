package dev.trackforge.player.feature.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.data.scan.ScanDryRun
import dev.trackforge.player.core.data.scan.ScanMode
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.data.scan.ScanTrigger
import dev.trackforge.player.core.data.setup.SetupSummary
import dev.trackforge.player.core.data.setup.SetupSummaryRepository
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * §18.0 Setup flow (BN-214): roots are added through the same path as the Music folders screen.
 * A picked tree is previewed by [ScanDryRun] first and committed only on [confirm] (R18.0-03,
 * BN-262). Leaving Setup ([markCompleted]) stops it opening by itself on later launches.
 */
@HiltViewModel
class SetupViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val scanScheduler: ScanScheduler,
    summaryRepository: SetupSummaryRepository,
    private val dryRun: ScanDryRun,
    private val settings: SettingsRepository,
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

    private var previewJob: Job? = null

    init {
        viewModelScope.launch {
            summaryRepository.observe().collect { s ->
                lastScanning = s.scanning
                _flow.update { it.onScanState(s.scanning) }
            }
        }
    }

    /**
     * [treeUri] already carries a persisted read grant (taken by the screen). R18.0-03: hold it and
     * run the dry-run preview; nothing is written until [confirm].
     */
    fun onPicked(treeUri: String, type: RootType) {
        _flow.update { it.onPicked(treeUri, type) }
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            val preview = withContext(Dispatchers.IO) { dryRun.preview(treeUri, type) }
            _flow.update { it.onPreview(treeUri, preview) }
        }
    }

    /** Commits the previewed tree through the same add path as the Music folders screen. */
    fun confirm() {
        val pending = _flow.value.pending ?: return
        if (!_flow.value.canConfirm) return
        _flow.update { it.onConfirmed() }
        viewModelScope.launch {
            // The same add path as the Music folders screen (RootsViewModel.addRoot).
            val current = libraryRepository.observeRoots().first().filterNot { it.removed }
            libraryRepository.addRoot(MusicRoots.append(current, pending.treeUri, pending.type))
            scanScheduler.scan(ScanMode.QUICK, ScanTrigger.USER)
        }
    }

    /** Drops the pending tree; returns its URI so the screen can release the grant it took. */
    fun cancelPending(): String? {
        val pending = _flow.value.pending ?: return null
        previewJob?.cancel()
        _flow.update { it.onCancelled() }
        return pending.treeUri
    }

    fun next() = _flow.update { it.next(hasMainRoot.value).onScanState(lastScanning) }

    /** R18.0-01: Setup was finished or skipped; it no longer opens by itself (BN-262). */
    fun markCompleted() {
        // NonCancellable: leaving Setup pops this destination and clears the ViewModel; the write
        // must not be dropped with viewModelScope (BN-268).
        viewModelScope.launch(NonCancellable) { settings.setValue(SettingsKeys.SETUP_COMPLETED, "true") }
    }
}
