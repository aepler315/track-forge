package dev.trackforge.player.feature.songs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SongsViewModel @Inject constructor(
    libraryRepository: LibraryRepository,
    private val queueRepository: QueueRepository,
) : ViewModel() {

    val songs: StateFlow<List<Song>> = libraryRepository.observeAllSongs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Tap-to-play: jumps the song to the front of the queue and makes it current (§18.1). */
    fun play(songId: Long) {
        viewModelScope.launch { queueRepository.playNow(songId) }
    }
}
