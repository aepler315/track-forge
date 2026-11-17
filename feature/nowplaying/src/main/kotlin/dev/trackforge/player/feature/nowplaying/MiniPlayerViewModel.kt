package dev.trackforge.player.feature.nowplaying

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackPresentation
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.VariantMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class MiniPlayerUiState(
    val song: Song? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val variantMode: VariantMode = VariantMode.MAIN,
    val stemsAltered: Boolean = false,
)

/** Live transport for the §18.6 mini-player bar. */
@HiltViewModel
class MiniPlayerViewModel @Inject constructor(
    private val playbackController: PlaybackController,
    presentation: PlaybackPresentation,
) : ViewModel() {

    val uiState: StateFlow<MiniPlayerUiState> = combine(
        presentation.phone,
        playbackController.stemMix,
    ) { session, mix ->
        MiniPlayerUiState(
            song = session.currentSong,
            isPlaying = session.isPlaying,
            positionMs = session.positionMs,
            durationMs = session.durationMs,
            variantMode = session.playbackState.variantMode,
            stemsAltered = mix.altered,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, MiniPlayerUiState())

    fun togglePlayPause() = playbackController.togglePlayPause()
    fun skipToNext() = playbackController.skipToNext()
    fun stop() = playbackController.stop()
}
