package dev.trackforge.player.feature.nowplaying

import androidx.lifecycle.ViewModelStore
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.*
import dev.trackforge.player.core.data.lyrics.*
import dev.trackforge.player.core.data.playback.*
import dev.trackforge.player.core.data.privacy.*
import dev.trackforge.player.core.data.waveform.*
import dev.trackforge.player.core.model.*
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Test

/** BN-124: a restored row held on an unreachable root shows as unavailable in Now Playing. */
@OptIn(ExperimentalCoroutinesApi::class)
class NowPlayingUnavailableTest {
    @Test
    fun `a held unavailable row shows storage not available and an engine error still wins`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val song = Song(
                id = 1, folderId = 2, normKey = "k", fileName = "a.flac", docUri = "content://sd/a",
                title = "A", artist = null, albumArtist = null, album = null, durationMs = 1000,
            )
            val entry = QueueEntry(QueueItem(10, 1, 0, QueueItemSource.APPEND), song)
            val raw = MutableStateFlow(
                PlaybackSession(
                    currentEntry = entry,
                    queue = listOf(entry),
                    currentUnavailable = SongAvailability.Reason.ROOT_UNAVAILABLE,
                ),
            )
            val errors = MutableStateFlow<EnginePlaybackError?>(null)
            val library = mockk<LibraryRepository> {
                every { observeAllFolders() } returns flowOf(listOf(Folder(id = 2, rootId = 1, relPath = "Music")))
                every { observeVariants(any()) } returns flowOf(emptyList())
                every { observeStemSet(any()) } returns flowOf(null)
                every { observeStemRegistry() } returns flowOf(emptyList())
            }
            val controller = mockk<PlaybackController> {
                every { session } returns raw
                every { stemMix } returns MutableStateFlow(StemMixSnapshot())
                every { effectivePractice } returns MutableStateFlow(null)
                every { speedTrainer } returns MutableStateFlow(SpeedTrainerSnapshot())
                every { engineError } returns errors
            }
            val practice = mockk<PracticeRepository> {
                every { observeLoops(any()) } returns flowOf(emptyList())
                every { observeMarkers(any()) } returns flowOf(emptyList())
            }
            val wave = mockk<WaveformRepository> { every { observe(any()) } returns flowOf(WaveformView()) }
            val settings = mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("") }
            val privacy = PrivacyController(settings, library, backgroundScope)
            val projection = PlaybackPresentation(controller, library, privacy, backgroundScope)
            val lyrics = mockk<LyricsRepository> {
                every { observe(any()) } returns MutableStateFlow(LyricsView())
                coEvery { resolve(any()) } returns null
            }
            val sleep = mockk<SleepTimerController> {
                every { running } returns MutableStateFlow(false)
                every { remainingMs } returns MutableStateFlow(0L)
            }
            val np = NowPlayingViewModel(controller, projection, library, practice, wave, settings, lyrics, privacy, sleep, mockk(relaxed = true))
            store.put("np", np)
            runCurrent()

            assertThat(np.uiState.value.currentSong?.title).isEqualTo("A")
            assertThat(np.uiState.value.playbackError).isEqualTo("Storage not available. Reconnect it, or press Play to skip.")

            errors.value = EnginePlaybackError("content://sd/a", EngineFailureStage.PREPARE, "x")
            runCurrent()
            assertThat(np.uiState.value.playbackError).isEqualTo("Playback failed. Select a track to retry.")

            errors.value = null
            raw.value = raw.value.copy(currentUnavailable = null)
            runCurrent()
            assertThat(np.uiState.value.playbackError).isNull()
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }
}
