package dev.trackforge.player.feature.songs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.data.search.SearchRepository
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SongsUiState(
    val query: String = "",
    val songs: List<Song> = emptyList(),
    val isSearching: Boolean = false,
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class SongsViewModel @Inject constructor(
    libraryRepository: LibraryRepository,
    private val queueRepository: QueueRepository,
    private val searchRepository: SearchRepository,
) : ViewModel() {

    private val query = MutableStateFlow("")

    /** Debounced so every keystroke doesn't re-run the §7 tiered/fuzzy scan against the full library. */
    private val searchResults = query
        .debounce(300)
        .flatMapLatest { q ->
            if (q.isBlank()) flowOf<List<Song>?>(null) else flow { emit(searchRepository.searchSongs(q)) }
        }

    val uiState: StateFlow<SongsUiState> = combine(
        query,
        libraryRepository.observeAllSongs(),
        searchResults,
    ) { query, allSongs, searchResults ->
        SongsUiState(query = query, songs = searchResults ?: allSongs, isSearching = query.isNotBlank())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SongsUiState())

    fun onQueryChange(value: String) {
        query.value = value
    }

    /** Tap-to-play: jumps the song to the front of the queue and makes it current (§18.1). */
    fun play(songId: Long) {
        viewModelScope.launch { queueRepository.playNow(songId) }
    }
}
