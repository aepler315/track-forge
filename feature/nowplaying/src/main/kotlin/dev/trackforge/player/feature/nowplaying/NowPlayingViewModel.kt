package dev.trackforge.player.feature.nowplaying

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackSession
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeMarker
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeMarker
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.SavedMix
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemMixRule
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.VariantMode
import dev.trackforge.player.core.model.VariantType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject

data class NowPlayingUiState(
    val currentSong: Song? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val variantMode: VariantMode = VariantMode.MAIN,
    val hasInstrumental: Boolean = false,
    val hasStems: Boolean = false,
    val stemSet: StemSet? = null,
    val stems: List<Stem> = emptyList(),
    val stemRegistry: List<StemRegistryEntry> = emptyList(),
    val currentMix: Map<String, StemMixRule> = emptyMap(),
    val loops: List<PracticeLoop> = emptyList(),
    val markers: List<PracticeMarker> = emptyList(),
    val practiceState: PracticeState? = null,
)

/**
 * Now Playing: transport (§9/§18.4) + practice-suite overlay data (§11). Audio still rides the
 * simulated engine until native decode lands; transport commands go through [PlaybackController]
 * so Media3 session state stays consistent.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class NowPlayingViewModel @Inject constructor(
    private val playbackController: PlaybackController,
    private val libraryRepository: LibraryRepository,
    private val practiceRepository: PracticeRepository,
) : ViewModel() {

    private val sessionMixTweaks = MutableStateFlow<Map<String, StemMixRule>>(emptyMap())

    val uiState: StateFlow<NowPlayingUiState> = playbackController.session
        .flatMapLatest { session ->
            val song = session.currentSong
            if (song == null) {
                flowOf(session.toUiState(
                    variantMode = VariantMode.MAIN,
                    hasInstrumental = false,
                    hasStems = false,
                    stemSet = null,
                    stems = emptyList(),
                    stemRegistry = emptyList(),
                    currentMix = emptyMap(),
                    loops = emptyList(),
                    markers = emptyList(),
                    practiceState = null
                ))
            } else {
                combine(
                    libraryRepository.observeVariants(song.id),
                    libraryRepository.observeStemSet(song.id),
                    libraryRepository.observeSavedMix(song.id),
                    sessionMixTweaks,
                    practiceRepository.observeLoops(song.id),
                    practiceRepository.observeMarkers(song.id),
                    practiceRepository.observeState(song.id),
                ) { variants, stemSet, savedMix, tweaks, loops, markers, practiceState ->
                    val stems = if (stemSet != null) libraryRepository.observeStems(stemSet.id).first() else emptyList()
                    val registry = libraryRepository.observeStemRegistry().first()
                    
                    // Precedence (§10): Global Profile (TODO) < Saved Mix < Session Tweaks
                    val baseMix = savedMix?.let { 
                        try {
                            Json.decodeFromString<Map<String, StemMixRule>>(it.mix)
                        } catch (e: Exception) {
                            emptyMap()
                        }
                    } ?: emptyMap()
                    
                    session.toUiState(
                        variantMode = session.playbackState.variantMode,
                        hasInstrumental = variants.any { it.type == VariantType.INSTRUMENTAL },
                        hasStems = stemSet != null,
                        stemSet = stemSet,
                        stems = stems,
                        stemRegistry = registry,
                        currentMix = baseMix + tweaks,
                        loops = loops,
                        markers = markers,
                        practiceState = practiceState
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NowPlayingUiState())

    fun play() = playbackController.play()
    fun pause() = playbackController.pause()
    fun togglePlayPause() = playbackController.togglePlayPause()
    fun skipToNext() = playbackController.skipToNext()
    fun skipToPrevious() = playbackController.skipToPrevious()
    fun seekTo(positionMs: Long) = playbackController.seekTo(positionMs)
    
    fun setVariantMode(mode: VariantMode) = playbackController.setVariantMode(mode)

    fun updateStemMix(stemName: String, rule: StemMixRule) {
        sessionMixTweaks.update { it + (stemName to rule) }
        // TODO: Push to engine once multi-lane lands
    }

    fun saveStemMix(songId: Long) {
        viewModelScope.launch {
            val mix = Json.encodeToString(uiState.value.currentMix)
            libraryRepository.saveMix(SavedMix(songId = songId, mix = mix))
        }
    }

    fun addLoop(songId: Long, name: String, startMs: Long, endMs: Long) {
        viewModelScope.launch { practiceRepository.addLoop(songId, name, startMs, endMs) }
    }

    fun removeLoop(songId: Long, loopId: Long) {
        viewModelScope.launch { practiceRepository.removeLoop(songId, loopId) }
    }

    fun toggleActiveLoop(songId: Long, loopId: Long, currentlyActive: Boolean) {
        viewModelScope.launch { practiceRepository.setActiveLoop(songId, if (currentlyActive) null else loopId) }
    }

    fun addMarkerAtCurrentPosition(songId: Long, label: String, positionMs: Long) {
        viewModelScope.launch { practiceRepository.addMarker(songId, label, positionMs) }
    }

    fun removeMarker(songId: Long, markerId: Long) {
        viewModelScope.launch { practiceRepository.removeMarker(songId, markerId) }
    }

    fun setSpeed(songId: Long, speedPct: Int) {
        // Routes through PlaybackController so native stretch is reconfigured live.
        playbackController.setPracticeSpeed(songId, speedPct)
    }

    fun setPitch(songId: Long, semitones: Int) {
        playbackController.setPracticePitch(songId, semitones, cents = 0)
    }

    fun setFormantPreserve(songId: Long, preserve: Boolean) {
        playbackController.setPracticeFormant(songId, preserve)
    }

    private fun PlaybackSession.toUiState(
        variantMode: VariantMode,
        hasInstrumental: Boolean,
        hasStems: Boolean,
        stemSet: StemSet?,
        stems: List<Stem>,
        stemRegistry: List<StemRegistryEntry>,
        currentMix: Map<String, StemMixRule>,
        loops: List<PracticeLoop>,
        markers: List<PracticeMarker>,
        practiceState: PracticeState?,
    ) = NowPlayingUiState(
        currentSong = currentSong,
        isPlaying = isPlaying,
        positionMs = positionMs,
        durationMs = durationMs,
        variantMode = variantMode,
        hasInstrumental = hasInstrumental,
        hasStems = hasStems,
        stemSet = stemSet,
        stems = stems,
        stemRegistry = stemRegistry,
        currentMix = currentMix,
        loops = loops,
        markers = markers,
        practiceState = practiceState,
    )
}
