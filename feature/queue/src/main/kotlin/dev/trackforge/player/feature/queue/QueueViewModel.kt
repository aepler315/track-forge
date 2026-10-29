package dev.trackforge.player.feature.queue

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.data.RemovedQueueItem
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackPresentation
import dev.trackforge.player.core.model.PlaybackState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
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
    presentation: PlaybackPresentation,
) : ViewModel() {

    private val removals = Channel<RemovedQueueItem>(Channel.BUFFERED)
    val removedItems = removals.receiveAsFlow()

    val uiState: StateFlow<QueueUiState> = presentation.phone.map { session ->
        QueueUiState(session.queue, session.playbackState)
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, QueueUiState())

    fun playItem(queueItemId: Long) {
        playbackController.playQueueItem(queueItemId)
    }

    fun remove(queueItemId: Long) {
        viewModelScope.launch {
            queueRepository.removeForUndo(queueItemId)?.let { removals.send(it) }
        }
    }

    suspend fun undo(removal: RemovedQueueItem): Boolean = queueRepository.restoreRemoved(removal)

    fun move(fromPosition: Int, toPosition: Int) {
        val entries = uiState.value.entries
        val from = entries.getOrNull(fromPosition)?.queueItem?.id ?: return
        val to = entries.getOrNull(toPosition)?.queueItem?.id ?: return
        viewModelScope.launch { queueRepository.moveItem(from, to) }
    }

    fun clear() {
        viewModelScope.launch { queueRepository.clear() }
    }
}
