package dev.trackforge.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.health.LibraryHealth
import dev.trackforge.player.core.data.health.LibraryHealthRepository
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LibraryHealthIssue
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HealthBucket(
    val type: HealthIssueType,
    val title: String,
    val issues: List<LibraryHealthIssue>,
)

data class LibraryHealthUiState(
    val buckets: List<HealthBucket> = emptyList(),
    val missing: List<Song> = emptyList(),
    val noArt: List<Song> = emptyList(),
    val songs: List<Song> = emptyList(),
) {
    val isEmpty: Boolean get() = buckets.isEmpty() && missing.isEmpty() && noArt.isEmpty()
}

@HiltViewModel
class LibraryHealthViewModel @Inject constructor(
    private val health: LibraryHealthRepository,
    library: LibraryRepository,
    privacy: PrivacyController,
) : ViewModel() {

    val uiState: StateFlow<LibraryHealthUiState> = combine(
        health.observeIssues(),
        health.observeMissingSongs(),
        health.observeNoArtSongs(),
        library.observeAllSongs(),
        combine(library.observeAllFolders(), privacy.state, ::Pair),
    ) { issues, missing, noArt, songs, folderPrivacy ->
        val (folders, privacyState) = folderPrivacy
        val visible = PrivacyFilter.visibleSongs(songs, folders, privacyState.revealed)
        val visibleIds = visible.map { it.id }.toSet()
        LibraryHealthUiState(
            buckets = LibraryHealth.buckets(issues).map { (type, rows) ->
                HealthBucket(
                    type,
                    LibraryHealth.title(type),
                    rows.filter { it.songId == null || it.songId in visibleIds },
                )
            }.filter { it.issues.isNotEmpty() },
            missing = PrivacyFilter.visibleSongs(missing, folders, privacyState.revealed),
            noArt = PrivacyFilter.visibleSongs(noArt, folders, privacyState.revealed),
            songs = visible,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryHealthUiState())

    fun ignore(issueId: Long) {
        viewModelScope.launch { health.ignoreIssue(issueId) }
    }

    fun locate(songId: Long, docUri: String, fileName: String) {
        viewModelScope.launch { health.locateSong(songId, docUri, fileName) }
    }

    fun rebind(issueId: Long, songId: Long) {
        viewModelScope.launch { health.rebindOrphan(issueId, songId) }
    }
}
