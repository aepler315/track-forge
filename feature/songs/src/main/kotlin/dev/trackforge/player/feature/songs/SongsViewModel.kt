package dev.trackforge.player.feature.songs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PlaylistRepository
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.data.SongAvailability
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
import dev.trackforge.player.core.data.search.LibraryGroupSearch
import dev.trackforge.player.core.data.search.LibrarySearchGroups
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
    val groups: LibrarySearchGroups = LibrarySearchGroups(),
    val detailTitle: String? = null,
    val isLoading: Boolean = false,
    /** §5 R5-05: songs whose root is unreachable — listed, greyed, skipped at prepare. */
    val unavailableSongIds: Set<Long> = emptySet(),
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
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val query = savedState.getStateFlow("query", "")
    private val selectedArtist = savedState.getStateFlow<String?>("searchArtist", null)
    private val selectedAlbumFolder = savedState.getStateFlow<Long?>("searchAlbumFolder", null)
    private val selectedAlbumTitle = savedState.getStateFlow<String?>("searchAlbumTitle", null)
    private val selection = combine(selectedArtist, selectedAlbumFolder, selectedAlbumTitle, ::Triple)

    /** Debounced so every keystroke doesn't re-run the §7 tiered/fuzzy scan against the full library. */
    private val searchResults = combine(
        query.debounce(300),
        privacy.state.map { it.revealed }.distinctUntilChanged(),
    ) { q, revealed -> q to revealed }
        .flatMapLatest { (q, revealed) ->
            if (q.isBlank()) {
                flowOf<Pair<String, List<Song>>?>(null)
            } else {
                flow { emit(q to searchRepository.searchSongs(q, privateRevealed = revealed)) }
            }
        }

    private val libraryState = combine(
        query,
        libraryRepository.observeAllSongs(),
        libraryRepository.observeAllFolders(),
        searchResults,
        privacy.state,
    ) { query, allSongs, folders, searchResults, privacyState ->
        val eligible = LibraryGroupSearch.eligibleSongs(allSongs, folders, privacyState.revealed)
        val eligibleIds = eligible.mapTo(HashSet()) { it.id }
        val source = if (query.isBlank()) allSongs else searchResults?.takeIf { it.first == query }?.second.orEmpty()
        SongsUiState(
            query = query,
            songs = if (query.isBlank()) PrivacyFilter.visibleSongs(source, folders, privacyState.revealed)
                else source.filter { it.id in eligibleIds },
            isSearching = query.isNotBlank(),
            groups = LibraryGroupSearch.search(query, eligible, folders),
            isLoading = query.isNotBlank() && searchResults?.first != query,
        ) to (eligible to folders)
    }

    val uiState: StateFlow<SongsUiState> = combine(
        libraryState,
        selection,
        libraryRepository.observeUnavailableRootIds(),
    ) { (base, library), selected, unavailableRoots ->
        val (eligible, folders) = library
        val (artist, folderId, albumTitle) = selected
        val state = when {
            folderId != null && albumTitle != null -> {
                val songs = LibraryBrowse.orderedTracks(eligible.filter { it.folderId == folderId && LibraryBrowse.albumTitle(it) == albumTitle })
                base.copy(detailTitle = if (songs.isEmpty()) "Unavailable music" else albumTitle, songs = songs, isLoading = false)
            }
            artist != null -> {
                val ids = LibraryBrowse.artistPage(eligible, artist).allSongIds.toSet()
                base.copy(detailTitle = if (ids.isEmpty()) "Unavailable music" else artist,
                    songs = LibraryBrowse.orderedTracks(eligible.filter { it.id in ids }), isLoading = false)
            }
            else -> base
        }
        state.copy(unavailableSongIds = SongAvailability.unavailableSongIds(state.songs, unavailableRoots, folders))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SongsUiState())

    val playlists: StateFlow<List<Playlist>> = playlistRepository.observePlaylists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun onQueryChange(value: String) {
        savedState["query"] = value
        closeSearchDetail()
    }

    fun openArtistResult(name: String) { savedState["searchArtist"] = name }

    fun openAlbumResult(key: AlbumKey) {
        savedState["searchAlbumFolder"] = key.folderId
        savedState["searchAlbumTitle"] = key.title
    }

    fun closeSearchDetail() {
        savedState["searchArtist"] = null
        savedState["searchAlbumFolder"] = null
        savedState["searchAlbumTitle"] = null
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

    fun createPlaylistAndAdd(name: String, song: Song) {
        val trimmed = name.trim().takeIf { it.isNotEmpty() } ?: return
        viewModelScope.launch {
            val id = playlistRepository.createPlaylist(trimmed)
            playlistRepository.addSong(id, song.id, song.fileName)
        }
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
