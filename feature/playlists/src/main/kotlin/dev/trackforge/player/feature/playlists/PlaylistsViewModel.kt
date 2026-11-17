package dev.trackforge.player.feature.playlists

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.common.M3u8Format
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PlaylistItemEntry
import dev.trackforge.player.core.data.PlaylistRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.playback.PlaybackContext
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.Playlist
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject

data class PlaylistsUiState(
    val playlists: List<Playlist> = emptyList(),
    val selected: Playlist? = null,
    val items: List<PlaylistItemEntry> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlaylistsViewModel @Inject constructor(
    private val playlistRepository: PlaylistRepository,
    private val playbackController: PlaybackController,
    libraryRepository: LibraryRepository,
    privacy: PrivacyController,
    @ApplicationContext private val context: Context,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val selectedId = savedState.getStateFlow<Long?>("playlistId", null)

    val availableSongs = combine(libraryRepository.observeAllSongs(), libraryRepository.observeAllFolders(), privacy.state) {
        songs, folders, privacyState ->
        PrivacyFilter.visibleSongs(songs, folders, privacyState.revealed)
            .filterNot { it.missing || it.excluded || it.isCueSource }
            .sortedBy { (it.title ?: it.fileName).lowercase() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val uiState: StateFlow<PlaylistsUiState> = combine(
        playlistRepository.observePlaylists(),
        selectedId.flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else playlistRepository.observeItems(id)
        },
        selectedId,
        libraryRepository.observeAllFolders(),
        privacy.state,
    ) { playlists, items, id, folders, privacyState ->
        val visibleItems = if (privacyState.revealed) {
            items
        } else {
            val hidden = PrivacyFilter.privateFolderIds(folders)
            items.filter { entry ->
                val song = entry.song
                song == null || song.folderId !in hidden
            }
        }
        PlaylistsUiState(
            playlists = playlists,
            selected = playlists.firstOrNull { it.id == id },
            items = visibleItems,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlaylistsUiState())

    fun open(playlistId: Long) {
        savedState["playlistId"] = playlistId
    }

    fun close() {
        savedState["playlistId"] = null
    }

    fun create(name: String) {
        val trimmed = name.trim().takeIf { it.isNotEmpty() } ?: return
        viewModelScope.launch {
            val id = playlistRepository.createPlaylist(trimmed)
            savedState["playlistId"] = id
        }
    }

    fun rename(name: String) {
        val id = selectedId.value ?: return
        val trimmed = name.trim().takeIf { it.isNotEmpty() } ?: return
        viewModelScope.launch { playlistRepository.renamePlaylist(id, trimmed) }
    }

    fun deleteSelected() {
        val id = selectedId.value ?: return
        viewModelScope.launch {
            playlistRepository.deletePlaylist(id)
            savedState["playlistId"] = null
        }
    }

    fun removeItem(itemId: Long) {
        val id = selectedId.value ?: return
        viewModelScope.launch { playlistRepository.removeItem(id, itemId) }
    }

    fun playItem(songId: Long) {
        val ids = uiState.value.items.mapNotNull { it.song?.id }
        // §19.3 Tap action (Ask falls back to Play in context here; chooser lives on Songs).
        playbackController.tapSong(songId, PlaybackContext.PLAYLIST, PlaybackContext.encodeList(ids))
    }

    fun playAll(shuffled: Boolean = false) {
        val ids = uiState.value.items.mapNotNull { it.song?.id }
        playbackController.playSongIds(
            ids,
            shuffle = shuffled,
            contextType = PlaybackContext.PLAYLIST,
            contextId = PlaybackContext.encodeList(ids),
        )
    }

    fun addNowPlaying() {
        val id = selectedId.value ?: return
        val song = playbackController.session.value.currentSong ?: return
        viewModelScope.launch { playlistRepository.addSong(id, song.id, song.fileName) }
    }

    /** Captures the destination before suspension; never adds to a newly selected playlist. */
    suspend fun addSongs(songIds: Set<Long>) {
        val id = checkNotNull(selectedId.value) { "No playlist selected" }
        val songs = availableSongs.value.filter { it.id in songIds }
        check(songs.size == songIds.size) { "Song visibility changed. Choose songs again." }
        playlistRepository.addSongs(id, songs)
    }

    /** SAF OpenDocument result → new playlist named from the file, then open it. */
    fun importFromUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.IO) {
                    val name = M3u8Format.playlistNameFromFileName(fileNameOf(uri))
                    val content = context.contentResolver.openInputStream(uri)?.use { stream ->
                        String(stream.readBytes(), Charsets.UTF_8)
                    } ?: return@withContext null
                    playlistRepository.importM3u8(name, content)
                }
                if (id != null) savedState["playlistId"] = id
            } catch (t: Throwable) {
                Timber.e(t, "m3u8 import failed")
            }
        }
    }

    /** SAF CreateDocument result ← current playlist as UTF-8 extended M3U. */
    fun exportToUri(uri: Uri) {
        val id = selectedId.value ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val text = playlistRepository.exportM3u8(id)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    }
                }
            } catch (t: Throwable) {
                Timber.e(t, "m3u8 export failed")
            }
        }
    }

    fun exportFileName(): String =
        M3u8Format.exportFileName(uiState.value.selected?.name ?: "Playlist")

    private fun fileNameOf(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Playlist"
    }
}
