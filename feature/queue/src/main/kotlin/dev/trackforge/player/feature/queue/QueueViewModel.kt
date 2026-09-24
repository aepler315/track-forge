package dev.trackforge.player.feature.queue

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.data.playback.PlaybackController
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

/** Explicit queue (§9): browse, remove, and tap-to-play via [PlaybackController]. */
@HiltViewModel
class QueueViewModel @Inject constructor(
    private val queueRepository: QueueRepository,
    private val playbackController: PlaybackController,
) : ViewModel() {

    val uiState: StateFlow<QueueUiState> = combine(
        queueRepository.observeQueueWithSongs(),
        queueRepository.observePlaybackState(),
    ) { entries, playbackState -> QueueUiState(entries, playbackState) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), QueueUiState())

    fun playItem(queueItemId: Long) {
        playbackController.playQueueItem(queueItemId)
    }

    fun remove(queueItemId: Long) {
        viewModelScope.launch { queueRepository.remove(queueItemId) }
    }

    fun move(fromPosition: Int, toPosition: Int) {
        viewModelScope.launch { queueRepository.move(fromPosition, toPosition) }
    }

    fun clear() {
        viewModelScope.launch { queueRepository.clear() }
    }
}
