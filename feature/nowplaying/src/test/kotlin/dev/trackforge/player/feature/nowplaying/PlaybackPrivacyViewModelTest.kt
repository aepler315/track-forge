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

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackPrivacyViewModelTest {
    @Test fun `unobserved phone views scrub private art notes and late lyrics before resubscribe`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val store=ViewModelStore()
        try {
            val song=Song(id=1,folderId=2,normKey="secret",fileName="secret.wav",docUri="content://secret",title="Secret",artist="Secret artist",albumArtist=null,album=null,durationMs=1000,artSource="content://secret-art")
            val entry=QueueEntry(QueueItem(10,1,0,QueueItemSource.APPEND),song)
            val raw=MutableStateFlow(PlaybackSession(currentEntry=entry,queue=listOf(entry),isPlaying=true))
            val notes=MutableStateFlow(PracticeState(songId=1,notes="Secret notes"))
            val lyricsState=MutableStateFlow(LyricsView())
            val errors=MutableStateFlow<EnginePlaybackError?>(null)
            val library=mockk<LibraryRepository> {
                every { observeAllFolders() } returns flowOf(listOf(Folder(id=2,rootId=1,relPath="Secret",flags=FolderFlag.PRIVATE.bit)))
                every { observeVariants(any()) } returns flowOf(emptyList())
                every { observeStemSet(any()) } returns flowOf(null)
                every { observeStemRegistry() } returns flowOf(emptyList())
            }
            val controller=mockk<PlaybackController> {
                every { session } returns raw
                every { stemMix } returns MutableStateFlow(StemMixSnapshot())
                every { effectivePractice } returns notes
                every { speedTrainer } returns MutableStateFlow(SpeedTrainerSnapshot())
                every { engineError } returns errors
            }
            val practice=mockk<PracticeRepository> {
                every { observeLoops(any()) } returns flowOf(emptyList())
                every { observeMarkers(any()) } returns flowOf(emptyList())
            }
            val wave=mockk<WaveformRepository> { every { observe(any()) } returns flowOf(WaveformView()) }
            val settings=mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("") }
            val privacy=PrivacyController(settings,library,backgroundScope)
            privacy.reveal()
            val projection=PlaybackPresentation(controller,library,privacy,backgroundScope)
            val lyrics=mockk<LyricsRepository> {
                every { observe(any()) } returns lyricsState
                coEvery { resolve(any()) } returns null
            }
            val sleep=mockk<SleepTimerController> {
                every { running } returns MutableStateFlow(false)
                every { remainingMs } returns MutableStateFlow(0L)
            }
            val np=NowPlayingViewModel(controller,projection,library,practice,wave,settings,lyrics,privacy,sleep, mockk(relaxed = true))
            val mini=MiniPlayerViewModel(controller,projection)
            store.put("np",np);store.put("mini",mini)
            runCurrent()
            assertThat(np.uiState.value.currentSong?.title).isEqualTo("Secret")
            assertThat(np.uiState.value.practiceState?.notes).isEqualTo("Secret notes")
            assertThat(mini.uiState.value.song?.artSource).isEqualTo("content://secret-art")
            // No UI subscriber: exceed the old WhileSubscribed timeout, then hide.
            advanceTimeBy(6000);privacy.onScreenOff();runCurrent()
            lyricsState.value=LyricsView(lyrics=Lyrics(1,LyricsSource.EMBEDDED,false,"Secret late lyrics"))
            notes.value=notes.value.copy(notes="Secret late notes");runCurrent()
            assertThat(np.uiState.value.currentSong).isNull()
            assertThat(np.uiState.value.practiceState).isNull()
            assertThat(np.uiState.value.lyrics.lyrics).isNull()
            assertThat(np.uiState.value.stemProfiles).isEmpty()
            assertThat(mini.uiState.value.song).isNull()
            errors.value=EnginePlaybackError("content://secret",EngineFailureStage.PREPARE,"Secret decoder message");runCurrent()
            assertThat(np.uiState.value.playbackError).isEqualTo("Playback failed. Select a track to retry.")
            errors.value=null;runCurrent();assertThat(np.uiState.value.playbackError).isNull()
            val relaunched=PrivacyController(settings,library,backgroundScope);runCurrent()
            assertThat(relaunched.state.value.revealed).isFalse()
        } finally { store.clear();Dispatchers.resetMain() }
    }
}
