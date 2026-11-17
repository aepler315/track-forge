package dev.trackforge.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.eq.EqSwapGeneration
import dev.trackforge.player.core.data.eq.EqEditSessionFactory
import dev.trackforge.player.core.data.eq.EqEditTarget
import dev.trackforge.player.core.data.output.AudioRouteMonitor
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.AudioEngine
import dev.trackforge.player.core.data.playback.SpectrumFeed
import dev.trackforge.player.core.common.EqResponse
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.engine.audio.EqBandType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class EqBandEditorUiState(
    val loading: Boolean = true,
    val model: EqEditorModel = EqEditorModel(EqPreset(id = "working", name = "Working")),
    /** Where edits go (§12 R12-22). */
    val targetLabel: String = "",
    val spectrumOverlay: Boolean = false,
    /** Live engine rate: the R12-02 clamp flag and the curve use it (§12). */
    val engineRateHz: Int = AudioEngine.DEFAULT_ENGINE_RATE_HZ,
) {
    val draft: EqPreset get() = model.current
    val dirty: Boolean get() = model.dirty
}

/**
 * Band editor (§19.5): curve + numeric entry + A/B, with live preview and Revert.
 *
 * On open, an [dev.trackforge.player.core.data.eq.EqEditSession] resolves the R12-22 target for
 * the active route. [EqEditorController] writes every change of the heard slot there (throttled),
 * so edits play live; Save marks the heard state as the new Revert point (BN-083).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class EqBandEditorViewModel @Inject constructor(
    private val sessions: EqEditSessionFactory,
    private val routeMonitor: AudioRouteMonitor,
    settings: SettingsRepository,
    engine: AudioEngine,
    @ApplicationScope private val appScope: CoroutineScope,
    private val eqSwaps: EqSwapGeneration,
    spectrumFeed: SpectrumFeed,
) : ViewModel() {

    /**
     * §12 [R12-04] live spectrum overlay (BN-213): plot-scaled band levels, or null while the
     * `eq.spectrumOverlay` toggle is off. Kept apart from [uiState] so 30 fps frames recompose only
     * the curve. The engine tap runs only while this is collected (the editor is on screen).
     */
    val spectrum: StateFlow<FloatArray?> = settings.observeValue("eq.spectrumOverlay")
        .map { it.toBooleanStrictOrNull() ?: false }
        .flatMapLatest { on ->
            if (!on) {
                flowOf(null)
            } else {
                spectrumFeed.frames(SPECTRUM_BANDS, EqResponse.MIN_HZ.toFloat(), EqResponse.MAX_HZ.toFloat())
                    .map { frame -> FloatArray(frame.size) { SpectrumFeed.toPlotDb(frame[it], EqCurve.RANGE_DB.toFloat()) } }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SPECTRUM_STOP_MS), null)

    private val controller = MutableStateFlow<EqEditorController?>(null)

    val uiState: StateFlow<EqBandEditorUiState> = combine(
        controller.flatMapLatest { c ->
            if (c == null) flowOf(null) else combine(c.model, c.target) { m, t -> m to t }
        },
        settings.observeValue("eq.spectrumOverlay").map { it.toBooleanStrictOrNull() ?: false },
        settings.observeValue("eq.enabled").map { it.toBooleanStrictOrNull() ?: false },
        engine.engineRateHz,
    ) { state, overlay, globalEqOn, rateHz ->
        if (state == null) {
            EqBandEditorUiState(loading = true, spectrumOverlay = overlay, engineRateHz = rateHz)
        } else {
            EqBandEditorUiState(
                loading = false,
                model = state.first,
                targetLabel = describe(state.second, globalEqOn),
                spectrumOverlay = overlay,
                engineRateHz = rateHz,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, EqBandEditorUiState())

    init {
        viewModelScope.launch {
            val session = sessions.open(routeMonitor.deviceKey.value)
            controller.value = EqEditorController(viewModelScope, session, flushScope = appScope, swaps = eqSwaps)
        }
    }

    /** Lands an edit the preview throttle was still holding when the editor closed. */
    override fun onCleared() {
        controller.value?.close()
    }

    private fun mutate(transform: (EqEditorModel) -> EqEditorModel) {
        controller.value?.mutate(transform)
    }

    fun update(transform: (EqPreset) -> EqPreset) = mutate { it.edit(transform) }

    fun updateBand(index: Int, transform: (EqBandSpec) -> EqBandSpec) = mutate { it.updateBand(index, transform) }

    fun addBand() = mutate { it.addBand() }

    fun removeBand(index: Int) = mutate { it.removeBand(index) }

    fun setPreamp(db: Float) = mutate { it.setPreamp(db) }

    fun dragBand(index: Int, freqHz: Float, gainDb: Float, q: Float?) =
        mutate { it.dragBand(index, freqHz, gainDb, q) }

    fun resetFlat() = mutate { it.resetFlat() }

    fun toggleAb() = mutate { it.toggleAb() }

    fun copyToOther() = mutate { it.copyToOther() }

    fun save() {
        controller.value?.save()
    }

    fun revert() {
        controller.value?.revert()
    }

    fun bandTypes(): List<EqBandType> = EqBandType.entries

    companion object {
        /** Spectrum bands across the plot width (10 Hz–24 kHz, log-spaced like the curve). */
        const val SPECTRUM_BANDS = 96
        /** Keep the tap running across a rotation, stop it soon after the editor leaves. */
        const val SPECTRUM_STOP_MS = 1_000L

        fun describe(t: EqEditTarget?, globalEqOn: Boolean = true): String = when (t) {
            null, EqEditTarget.Global ->
                if (globalEqOn) {
                    "Editing the global EQ (used by outputs that follow global)"
                } else {
                    "Editing the global EQ. The Equalizer is off in settings, so these changes " +
                        "are not heard on this output until you turn it on"
                }
            is EqEditTarget.BoundPreset ->
                "Editing preset “${t.presetName}”, bound to ${t.profile.displayName}"
            is EqEditTarget.BoundBuiltIn ->
                "${t.profile.displayName} uses built-in “${t.builtInName}”. " +
                    "Your first change creates a Custom preset for this output"
        }
    }
}
