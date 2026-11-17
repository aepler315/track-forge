package dev.trackforge.player.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.browse.AlbumKey
import dev.trackforge.player.core.data.browse.AlbumPage
import dev.trackforge.player.core.data.browse.ArtistPage
import dev.trackforge.player.core.data.browse.ArtistRow
import dev.trackforge.player.core.data.browse.ArtistSort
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

data class ArtistsUiState(
    val sort: ArtistSort = ArtistSort.NAME,
    val artists: List<ArtistRow> = emptyList(),
    val page: ArtistPage? = null,
    val album: AlbumPage? = null,
)

@HiltViewModel
class ArtistsViewModel @Inject constructor(
    libraryRepository: LibraryRepository,
    statsRepository: StatsRepository,
    privacy: PrivacyController,
    private val playbackController: PlaybackController,
) : ViewModel() {

    private val sort = MutableStateFlow(ArtistSort.NAME)
    private val selectedArtist = MutableStateFlow<String?>(null)
    private val selectedAlbum = MutableStateFlow<AlbumKey?>(null)

    val uiState: StateFlow<ArtistsUiState> = combine(
        combine(
            libraryRepository.observeAllSongs(),
            libraryRepository.observeAllFolders(),
            statsRepository.observeDailyStats(),
            ::Triple,
        ),
        sort,
        selectedArtist,
        selectedAlbum,
        privacy.state,
    ) { library, sort, artistName, albumKey, privacyState ->
        val (allSongs, folders, stats) = library
        val songs = PrivacyFilter.visibleSongs(allSongs, folders, privacyState.revealed)
        val counts = LibraryBrowse.playCounts(stats)
        val page = artistName?.let { LibraryBrowse.artistPage(songs, it, folders, counts) }
        ArtistsUiState(
            sort = sort,
            artists = LibraryBrowse.artists(songs, folders, counts, sort),
            page = page,
            album = albumKey?.let { LibraryBrowse.albumPage(songs, it, folders) },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ArtistsUiState())

    fun cycleSort() {
        sort.value = sort.value.next()
    }

    fun setSort(value: ArtistSort) {
        sort.value = value
    }

    fun openArtist(name: String) {
        selectedArtist.value = name
        selectedAlbum.value = null
    }

    fun openAlbum(key: AlbumKey) {
        selectedAlbum.value = key
    }

    fun back() {
        if (selectedAlbum.value != null) {
            selectedAlbum.value = null
        } else {
            selectedArtist.value = null
        }
    }

    fun playIds(ids: List<Long>, shuffled: Boolean = false) {
        val artist = uiState.value.page?.name
        playbackController.playSongIds(
            ids,
            shuffle = shuffled,
            honorShuffleExclusions = false,
            contextType = if (artist != null) PlaybackContext.ARTIST else PlaybackContext.LIST,
            contextId = artist ?: PlaybackContext.encodeList(ids),
        )
    }

    fun playSong(songId: Long) {
        val artist = uiState.value.page?.name
        // §19.3 Tap action (Ask falls back to Play in context here; chooser lives on Songs).
        if (artist != null) {
            playbackController.tapSong(songId, PlaybackContext.ARTIST, artist)
        } else {
            playbackController.tapSong(songId, PlaybackContext.ALL_SONGS)
        }
    }
}
