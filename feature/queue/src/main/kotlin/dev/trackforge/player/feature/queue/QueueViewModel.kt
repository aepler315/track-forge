package dev.trackforge.player.feature.queue

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.model.PlaybackState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class QueueUiState(
    val entries: List<QueueEntry> = emptyList(),
    val playbackState: PlaybackState = PlaybackState(),
)

/** Thin M2 checkpoint: the explicit queue (§9) is browsable and controllable from the UI. */
@HiltViewModel
class QueueViewModel @Inject constructor(
    private val queueRepository: QueueRepository,
) : ViewModel() {

    val uiState: StateFlow<QueueUiState> = combine(
        queueRepository.observeQueueWithSongs(),
        queueRepository.observePlaybackState(),
    ) { entries, playbackState -> QueueUiState(entries, playbackState) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), QueueUiState())

    fun playItem(queueItemId: Long) {
        viewModelScope.launch { queueRepository.setCurrentItem(queueItemId, positionMs = 0) }
    }

    fun remove(queueItemId: Long) {
        viewModelScope.launch { queueRepository.remove(queueItemId) }
    }

    fun clear() {
        viewModelScope.launch { queueRepository.clear() }
    }
}
