package dev.trackforge.player.feature.songs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PlaylistRepository
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.data.browse.AlbumKey
import dev.trackforge.player.core.data.browse.AlbumPage
import dev.trackforge.player.core.data.browse.ArtistPage
import dev.trackforge.player.core.data.browse.LibraryBrowse
import dev.trackforge.player.core.data.browse.SongStats
import dev.trackforge.player.core.data.playback.PlaybackContext
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.TapOutcome
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.search.SearchRepository
import dev.trackforge.player.core.data.stats.StatsRepository
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Playlist
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.VariantMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class SongsUiState(
    val query: String = "",
    val songs: List<Song> = emptyList(),
    val isSearching: Boolean = false,
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class SongsViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val privacy: PrivacyController,
    private val playbackController: PlaybackController,
    private val searchRepository: SearchRepository,
    private val queueRepository: QueueRepository,
    private val playlistRepository: PlaylistRepository,
    private val statsRepository: StatsRepository,
    private val practiceRepository: PracticeRepository,
) : ViewModel() {

    private val query = MutableStateFlow("")

    /** Debounced so every keystroke doesn't re-run the §7 tiered/fuzzy scan against the full library. */
    private val searchResults = combine(
        query.debounce(300),
        privacy.state.map { it.revealed }.distinctUntilChanged(),
    ) { q, revealed -> q to revealed }
        .flatMapLatest { (q, revealed) ->
            if (q.isBlank()) {
                flowOf<List<Song>?>(null)
            } else {
                flow { emit(searchRepository.searchSongs(q, privateRevealed = revealed)) }
            }
        }

    val uiState: StateFlow<SongsUiState> = combine(
        query,
        libraryRepository.observeAllSongs(),
        libraryRepository.observeAllFolders(),
        searchResults,
        privacy.state,
    ) { query, allSongs, folders, searchResults, privacyState ->
        val source = searchResults ?: allSongs
        SongsUiState(
            query = query,
            songs = PrivacyFilter.visibleSongs(source, folders, privacyState.revealed),
            isSearching = query.isNotBlank(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SongsUiState())

    val playlists: StateFlow<List<Playlist>> = playlistRepository.observePlaylists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun onQueryChange(value: String) {
        query.value = value
    }

    /** Song id awaiting the §19.3 "Ask" chooser (Play in context · Play only · Play next · Add to queue). */
    private val _askSongId = MutableStateFlow<Long?>(null)
    val askSongId: StateFlow<Long?> = _askSongId

    /** Tap on a song row: applies the §19.3 Tap action (R19.3-01). */
    fun play(songId: Long) {
        val (type, id) = tapContext()
        viewModelScope.launch {
            if (playbackController.onSongTapped(songId, type, id) == TapOutcome.ASK) {
                _askSongId.value = songId
            }
        }
    }

    /** Play in context regardless of the tap setting (chooser, Practice). */
    fun playInContext(songId: Long) {
        val (type, id) = tapContext()
        playbackController.playSong(songId, contextType = type, contextId = id)
    }

    fun playOnly(songId: Long) = playbackController.playOnly(songId)

    fun dismissAsk() {
        _askSongId.value = null
    }

    /** The list containing the tapped song: search results, else all songs. */
    private fun tapContext(): Pair<String, String> {
        val state = uiState.value
        return if (state.isSearching) {
            PlaybackContext.SEARCH to PlaybackContext.encodeList(state.songs.map { it.id })
        } else {
            PlaybackContext.ALL_SONGS to ""
        }
    }

    /** §19.3 Play-next insertion is applied by the controller (plays when nothing is current). */
    fun playNext(songId: Long) = playbackController.playNext(songId)

    fun addToQueue(songId: Long) = playbackController.addToQueue(songId)

    fun addToPlaylist(playlistId: Long, song: Song) {
        viewModelScope.launch { playlistRepository.addSong(playlistId, song.id, song.fileName) }
    }

    suspend fun variantAvailability(songId: Long): Pair<Boolean, Boolean> {
        val inst = libraryRepository.instrumentalUri(songId) != null
        val stems = libraryRepository.stemsForSong(songId).isNotEmpty()
        return inst to stems
    }

    fun playVariant(songId: Long, mode: VariantMode) {
        playbackController.playSong(songId, variantMode = mode)
    }

    fun deleteFile(songId: Long) {
        viewModelScope.launch { libraryRepository.deleteSongFile(songId) }
    }

    fun playIds(ids: List<Long>, shuffled: Boolean) {
        playbackController.playSongIds(
            ids,
            shuffle = shuffled,
            honorShuffleExclusions = false,
            contextType = PlaybackContext.LIST,
            contextId = PlaybackContext.encodeList(ids),
        )
    }

    fun setTrim(songId: Long, trimDb: Float) {
        viewModelScope.launch { practiceRepository.setTrimDb(songId, trimDb) }
    }

    fun songStats(songId: Long): Flow<SongStats.Summary> =
        statsRepository.observeEventsForSong(songId).map { SongStats.summarize(it) }

    fun trimDb(songId: Long): Flow<Float> =
        practiceRepository.observeState(songId).map { it.trimDb }

    suspend fun artistPage(song: Song): ArtistPage {
        val (songs, folders) = visibleLibrary()
        return LibraryBrowse.artistPage(songs, LibraryBrowse.displayArtist(song), folders)
    }

    suspend fun albumPage(song: Song): AlbumPage? {
        val key = LibraryBrowse.albumKey(song) ?: return null
        return albumPage(key)
    }

    suspend fun albumPage(key: AlbumKey): AlbumPage? {
        val (songs, folders) = visibleLibrary()
        return LibraryBrowse.albumPage(songs, key, folders)
    }

    private suspend fun visibleLibrary(): Pair<List<Song>, List<Folder>> {
        val folders = libraryRepository.observeAllFolders().first()
        val songs = PrivacyFilter.visibleSongs(
            libraryRepository.observeAllSongs().first(),
            folders,
            privacy.state.first().revealed,
        )
        return songs to folders
    }
}
