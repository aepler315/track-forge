package dev.trackforge.player.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.browse.AlbumKey
import dev.trackforge.player.core.data.browse.AlbumPage
import dev.trackforge.player.core.data.browse.AlbumRow
import dev.trackforge.player.core.data.browse.AlbumSort
import dev.trackforge.player.core.data.browse.LibraryBrowse
import dev.trackforge.player.core.data.playback.PlaybackContext
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.stats.StatsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class AlbumsUiState(
    val sort: AlbumSort = AlbumSort.NAME,
    val albums: List<AlbumRow> = emptyList(),
    val page: AlbumPage? = null,
)

@HiltViewModel
class AlbumsViewModel @Inject constructor(
    libraryRepository: LibraryRepository,
    statsRepository: StatsRepository,
    privacy: PrivacyController,
    private val playbackController: PlaybackController,
) : ViewModel() {

    private val sort = MutableStateFlow(AlbumSort.NAME)
    private val selectedAlbum = MutableStateFlow<AlbumKey?>(null)

    val uiState: StateFlow<AlbumsUiState> = combine(
        combine(
            libraryRepository.observeAllSongs(),
            libraryRepository.observeAllFolders(),
            statsRepository.observeDailyStats(),
            ::Triple,
        ),
        sort,
        selectedAlbum,
        privacy.state,
    ) { library, sort, albumKey, privacyState ->
        val (allSongs, folders, stats) = library
        val songs = PrivacyFilter.visibleSongs(allSongs, folders, privacyState.revealed)
        val counts = LibraryBrowse.playCounts(stats)
        AlbumsUiState(
            sort = sort,
            albums = LibraryBrowse.albums(songs, folders, counts, sort),
            page = albumKey?.let { LibraryBrowse.albumPage(songs, it, folders) },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AlbumsUiState())

    fun cycleSort() {
        sort.value = sort.value.next()
    }

    fun setSort(value: AlbumSort) {
        sort.value = value
    }

    fun open(key: AlbumKey) {
        selectedAlbum.value = key
    }

    fun close() {
        selectedAlbum.value = null
    }

    fun playIds(ids: List<Long>, shuffled: Boolean = false) {
        val key = uiState.value.page?.key
        playbackController.playSongIds(
            ids,
            shuffle = shuffled,
            honorShuffleExclusions = false,
            contextType = if (key != null) PlaybackContext.ALBUM else PlaybackContext.LIST,
            contextId = key?.let { PlaybackContext.encodeAlbum(it) } ?: PlaybackContext.encodeList(ids),
        )
    }

    fun playSong(songId: Long) {
        val key = uiState.value.page?.key
        // §19.3 Tap action (Ask falls back to Play in context here; chooser lives on Songs).
        if (key != null) {
            playbackController.tapSong(songId, PlaybackContext.ALBUM, PlaybackContext.encodeAlbum(key))
        } else {
            playbackController.tapSong(songId, PlaybackContext.ALL_SONGS)
        }
    }
}
