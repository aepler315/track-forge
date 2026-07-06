package dev.trackforge.player.feature.nowplaying

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.model.PlaybackState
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
    val playbackState: PlaybackState = PlaybackState(),
    val loops: List<PracticeLoop> = emptyList(),
    val markers: List<PracticeMarker> = emptyList(),
    val practiceState: PracticeState? = null,
)

/**
 * Thin M3 checkpoint: the practice suite (saved A-B loops, cue markers, speed) is usable for
 * whatever song is current in the queue. No transport controls here — actual playback is
 * engine work that hasn't landed yet (§B/§C); this only proves the practice data is wired.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class NowPlayingViewModel @Inject constructor(
    private val queueRepository: QueueRepository,
    private val practiceRepository: PracticeRepository,
) : ViewModel() {

    private val currentSongAndPlayback = combine(
        queueRepository.observeQueueWithSongs(),
        queueRepository.observePlaybackState(),
    ) { entries, playbackState ->
        val currentSong = entries.firstOrNull { it.queueItem.id == playbackState.currentQueueItemId }?.song
        currentSong to playbackState
    }

    val uiState: StateFlow<NowPlayingUiState> = currentSongAndPlayback
        .flatMapLatest { (song, playbackState) ->
            if (song == null) {
                flowOf(NowPlayingUiState(currentSong = null, playbackState = playbackState))
            } else {
                combine(
                    practiceRepository.observeLoops(song.id),
                    practiceRepository.observeMarkers(song.id),
                    practiceRepository.observeState(song.id),
                ) { loops, markers, practiceState ->
                    NowPlayingUiState(song, playbackState, loops, markers, practiceState)
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NowPlayingUiState())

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
        viewModelScope.launch { practiceRepository.setSpeed(songId, speedPct) }
    }
}
