package dev.trackforge.player.feature.nowplaying

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackSession
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeMarker
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NowPlayingUiState(
    val currentSong: Song? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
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
    private val practiceRepository: PracticeRepository,
) : ViewModel() {

    val uiState: StateFlow<NowPlayingUiState> = playbackController.session
        .flatMapLatest { session ->
            val song = session.currentSong
            if (song == null) {
                flowOf(session.toUiState(loops = emptyList(), markers = emptyList(), practiceState = null))
            } else {
                combine(
                    practiceRepository.observeLoops(song.id),
                    practiceRepository.observeMarkers(song.id),
                    practiceRepository.observeState(song.id),
                ) { loops, markers, practiceState ->
                    session.toUiState(loops, markers, practiceState)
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
        loops: List<PracticeLoop>,
        markers: List<PracticeMarker>,
        practiceState: PracticeState?,
    ) = NowPlayingUiState(
        currentSong = currentSong,
        isPlaying = isPlaying,
        positionMs = positionMs,
        durationMs = durationMs,
        loops = loops,
        markers = markers,
        practiceState = practiceState,
    )
}
