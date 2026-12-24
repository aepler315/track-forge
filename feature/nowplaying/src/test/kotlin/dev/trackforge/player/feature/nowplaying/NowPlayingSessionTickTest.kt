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

/**
 * BN-283: position ticks must not rebuild Now Playing's per-song flows. They did: every session
 * emission re-subscribed the Room queries, settings and lyrics and reloaded the waveform, and a
 * song whose waveform cannot be decoded (ALAC on the emulator) was re-decoded on every tick.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NowPlayingSessionTickTest {

    private fun song(id: Long, title: String) = Song(
        id = id, folderId = 2, normKey = "k$id", fileName = "$title.flac", docUri = "content://x/$id",
        title = title, artist = null, albumArtist = null, album = null, durationMs = 12_000,
    )

    @Test
    fun `position ticks update the ui without reloading the song's waveform or library flows`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val a = QueueEntry(QueueItem(10, 1, 0, QueueItemSource.APPEND), song(1, "A"))
            val b = QueueEntry(QueueItem(11, 2, 1, QueueItemSource.APPEND), song(2, "B"))
            val raw = MutableStateFlow(PlaybackSession(currentEntry = a, queue = listOf(a, b), isPlaying = true))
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
                every { engineError } returns MutableStateFlow(null)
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

            for (pos in 200L..6_000L step 200L) {
                raw.value = raw.value.copy(positionMs = pos)
                runCurrent()
                assertThat(np.uiState.value.positionMs).isEqualTo(pos)
            }
            verify(exactly = 1) { wave.observe(match { it.id == 1L }) }
            verify(exactly = 1) { library.observeVariants(1L) }
            verify(exactly = 1) { lyrics.observe(1L) }

            raw.value = raw.value.copy(currentEntry = b, positionMs = 0L)
            runCurrent()
            assertThat(np.uiState.value.currentSong?.title).isEqualTo("B")
            assertThat(np.uiState.value.positionMs).isEqualTo(0L)
            verify(exactly = 1) { wave.observe(match { it.id == 2L }) }

            raw.value = raw.value.copy(positionMs = 400L, isPlaying = false)
            runCurrent()
            assertThat(np.uiState.value.positionMs).isEqualTo(400L)
            assertThat(np.uiState.value.isPlaying).isFalse()
            verify(exactly = 1) { wave.observe(match { it.id == 2L }) }
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }
}
