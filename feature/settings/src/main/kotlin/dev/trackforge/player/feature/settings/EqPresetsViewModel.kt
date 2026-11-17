package dev.trackforge.player.feature.settings

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.eq.EqSwapGeneration
import dev.trackforge.player.core.data.eq.AutoEqImporter
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.WseqCodec
import dev.trackforge.player.core.data.eq.WseqImporter
import dev.trackforge.player.core.model.EqPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

data class EqPresetsUiState(
    val library: List<EqPreset> = emptyList(),
    val workingName: String = "Working",
    val showAutoEq: Boolean = false,
    val showWseq: Boolean = false,
    /** Preset waiting for an ACTION_CREATE_DOCUMENT destination (§20.4 R20-16). */
    val pendingExport: EqPreset? = null,
    /** Chooser-ready ACTION_SEND for a shared `.wseq` (FileProvider temporary read grant). */
    val pendingShare: Intent? = null,
    val message: String? = null,
)

@HiltViewModel
class EqPresetsViewModel @Inject constructor(
    private val store: EqPresetStore,
    private val importer: WseqImporter,
    private val eqSwaps: EqSwapGeneration,
) : ViewModel() {

    private val showAutoEq = MutableStateFlow(false)
    private val showWseq = MutableStateFlow(false)
    private val pendingExport = MutableStateFlow<EqPreset?>(null)
    private val pendingShare = MutableStateFlow<Intent?>(null)
    private val message = MutableStateFlow<String?>(null)

    val uiState: StateFlow<EqPresetsUiState> = combine(
        store.observeLibrary(),
        store.observeWorking(),
        showAutoEq,
        showWseq,
        pendingExport,
    ) { library, working, autoEq, wseq, export ->
        EqPresetsUiState(
            library = library,
            workingName = working.name,
            showAutoEq = autoEq,
            showWseq = wseq,
            pendingExport = export,
        )
    }.combine(message) { state, msg ->
        state.copy(message = msg)
    }.combine(pendingShare) { state, share ->
        state.copy(pendingShare = share)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EqPresetsUiState())

    fun showAutoEqDialog(show: Boolean) {
        showAutoEq.value = show
        if (!show) message.value = null
    }

    fun showWseqDialog(show: Boolean) {
        showWseq.value = show
        if (!show) message.value = null
    }

    fun clearMessage() {
        message.value = null
    }

    fun loadIntoWorking(id: String) {
        viewModelScope.launch {
            // R12-15: loading a preset is a chain swap (crossfade), announced before the write.
            eqSwaps.bump()
            if (store.loadIntoWorking(id)) {
                message.value = "Loaded into band editor"
            } else {
                message.value = "Preset not found"
            }
        }
    }

    fun saveWorkingAs(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            message.value = "Enter a name"
            return
        }
        viewModelScope.launch {
            val working = store.getWorking()
            val preset = working.copy(
                id = UUID.randomUUID().toString(),
                name = trimmed,
                builtIn = false,
            )
            store.upsert(preset)
            message.value = "Saved “$trimmed”"
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            val p = store.getById(id)
            if (p?.builtIn == true && p.id == "flat") {
                message.value = "Cannot delete the Flat preset"
                return@launch
            }
            store.remove(id)
        }
    }

    fun importAutoEq(text: String, name: String) {
        val result = AutoEqImporter.parse(text, name.ifBlank { "AutoEq import" })
        if (result.parsedFilters == 0 && result.preset.preampDb == 0f) {
            message.value = result.warnings.firstOrNull() ?: "Nothing parsed"
            return
        }
        viewModelScope.launch {
            store.upsert(result.preset)
            store.saveWorking(result.preset.copy(id = "working", builtIn = false))
            showAutoEq.value = false
            message.value = "Imported ${result.parsedFilters} filters" +
                (if (result.warnings.isNotEmpty()) " (${result.warnings.size} warnings)" else "")
        }
    }

    /** Pasted `.wseq` JSON; validated off the main thread (§20 R20-17). */
    fun importWseq(text: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) { WseqCodec.decode(text) }
            applyImport(result)
        }
    }

    /** ACTION_OPEN_DOCUMENT result: read at most 256 KB on IO, then validate (§20 R20-16/17). */
    fun importWseqFile(resolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    WseqImporter.classify(resolver.openInputStream(uri)?.use { WseqCodec.readCapped(it) })
                } catch (t: Exception) {
                    Timber.w(t, ".wseq read failed")
                    WseqCodec.Result.Error("Could not read the file")
                }
            }
            applyImport(result)
        }
    }

    /** Same path as the VIEW/SEND handler ([WseqImporter], BN-163). */
    private suspend fun applyImport(result: WseqCodec.Result) {
        val outcome = importer.import(result)
        if (outcome is WseqImporter.Outcome.Imported) showWseq.value = false
        message.value = outcome.message
    }

    /**
     * Share through the app's cache-scoped FileProvider (§20 [R20-16]): writes `<name>.wseq` under
     * `cache/shared/` and hands the screen a temporary-read-grant ACTION_SEND intent (BN-163).
     */
    fun sharePreset(context: Context, id: String) {
        // The application context: the IO write must not keep a destroyed Activity alive.
        val appContext = context.applicationContext
        viewModelScope.launch {
            val preset = store.getById(id) ?: run {
                message.value = "Preset not found"
                return@launch
            }
            val intent = withContext(Dispatchers.IO) {
                try {
                    WseqShare.shareIntent(appContext, preset)
                } catch (t: Exception) {
                    Timber.w(t, ".wseq share failed")
                    null
                }
            }
            if (intent == null) message.value = "Share failed" else pendingShare.value = intent
        }
    }

    /** The screen launched [EqPresetsUiState.pendingShare]. */
    fun shareLaunched() {
        pendingShare.value = null
    }

    /** Starts an export: the screen launches ACTION_CREATE_DOCUMENT for [pendingExport]. */
    fun exportPreset(id: String) {
        viewModelScope.launch {
            pendingExport.value = store.getById(id) ?: run {
                message.value = "Preset not found"
                null
            }
        }
    }

    fun cancelExport() {
        pendingExport.value = null
    }

    fun writeExport(resolver: ContentResolver, uri: Uri) {
        val preset = pendingExport.value ?: return
        pendingExport.value = null
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    resolver.openOutputStream(uri, "wt")?.use { out ->
                        out.write(WseqCodec.encode(preset).toByteArray(Charsets.UTF_8))
                    } != null
                } catch (t: Exception) {
                    Timber.w(t, ".wseq export failed")
                    false
                }
            }
            message.value = if (ok) "Exported “${preset.name}”" else "Export failed"
        }
    }
}
