package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.SavedMix
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemMixRule
import dev.trackforge.player.core.model.StemProfile
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantMode
import dev.trackforge.player.core.model.VariantType
import dev.trackforge.player.core.common.SilenceMeasure
import dev.trackforge.player.core.common.SpeedTrainer
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeMarker
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.data.output.AudioRouteMonitor
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.data.output.PlaybackDspBuilder
import dev.trackforge.player.core.data.stats.ListenEndReason
import dev.trackforge.player.core.data.stats.ListenRecorder
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackControllerTest {

    private fun controller(
        queue: FakeQueueRepository,
        engine: AudioEngine,
        scope: TestScope,
        library: FakeLibraryRepository = FakeLibraryRepository(),
        settings: FakeSettingsRepository = FakeSettingsRepository(),
        practice: PracticeRepository? = null,
        listenRecorder: ListenRecorder = mockk(relaxed = true),
    ): PlaybackController {
        val eq = EqPresetStore(settings)
        val reverb = ReverbPresetStore(settings)
        val dsp = PlaybackDspBuilder(settings, eq, reverb)
        val profiles = OutputProfileStore(settings)
        val route = mockk<AudioRouteMonitor>(relaxed = true)
        every { route.deviceKey } returns MutableStateFlow("SPEAKER")
        val silence = mockk<SilenceScanner>(relaxed = true)
        coEvery {
            silence.measure(any(), any(), any(), any(), any())
        } returns SilenceMeasure()
        val practiceRepo = practice ?: mockk<PracticeRepository>(relaxed = true).also { repo ->
            every { repo.observeState(any()) } returns flowOf(PracticeState(songId = 0))
            every { repo.observeLoops(any()) } returns flowOf(emptyList())
        }
        return PlaybackController(
            queue, library, engine, settings, dsp, profiles, route, silence, practiceRepo,
            listenRecorder, scope,
        )
    }

    @Test
    fun `playSong prepares engine and starts playback`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)

        val song = sampleSong(id = 1, durationMs = 30_000)
        queue.seedSongs(song)

        controller.playSong(song.id)
        // runCurrent only — advanceUntilIdle would spin forever on the engine ticker.
        scope.runCurrent()

        assertThat(engine.state.value.preparedUri).isEqualTo(song.docUri)
        assertThat(engine.state.value.isPlaying).isTrue()
        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(1L)
        assertThat(controller.session.value.playWhenReady).isTrue()
    }

    @Test
    fun `long track resumes from saved last position`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        practice.setLastPosition(1, 90_000L)
        val controller = controller(queue, engine, scope, practice = practice)

        val song = sampleSong(id = 1, durationMs = 15 * 60_000L)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()

        assertThat(engine.state.value.positionMs).isEqualTo(90_000L)
    }

    @Test
    fun `short track ignores stored last position`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        practice.setLastPosition(1, 10_000L)
        val controller = controller(queue, engine, scope, practice = practice)

        val song = sampleSong(id = 1, durationMs = 30_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()

        assertThat(engine.state.value.positionMs).isEqualTo(0L)
    }

    @Test
    fun `playSongIds replaces the queue and starts the first song`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)

        val a = sampleSong(id = 1, durationMs = 10_000, uri = "content://a")
        val b = sampleSong(id = 2, durationMs = 10_000, uri = "content://b")
        queue.seedSongs(a, b)

        controller.playSongIds(listOf(1L, 2L))
        scope.runCurrent()

        assertThat(engine.state.value.preparedUri).isEqualTo(a.docUri)
        assertThat(engine.state.value.isPlaying).isTrue()
        assertThat(controller.session.value.queue.map { it.song.id }).containsExactly(1L, 2L).inOrder()
        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(1L)
    }

    @Test
    fun `global shuffle drops EXCL_SHUFFLE songs and explicit shuffle keeps them`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val controller = controller(queue, engine, scope, library)

        val open = sampleSong(id = 1, durationMs = 10_000, uri = "content://a").copy(folderId = 1)
        val skipped = sampleSong(id = 2, durationMs = 10_000, uri = "content://b").copy(folderId = 2)
        library.allSongs.value = listOf(open, skipped)
        library.folders.value = listOf(
            Folder(id = 1, rootId = 1, relPath = "Open"),
            Folder(id = 2, rootId = 1, relPath = "Skip", flags = FolderFlag.EXCL_SHUFFLE.bit),
        )
        queue.seedSongs(open, skipped)

        controller.playSongIds(listOf(1L, 2L), shuffle = true, honorShuffleExclusions = true)
        scope.runCurrent()
        assertThat(controller.session.value.queue.map { it.song.id }).containsExactly(1L)
        assertThat(controller.session.value.playbackState.shuffleMode).isEqualTo(ShuffleMode.SONGS)

        controller.playSongIds(listOf(1L, 2L), shuffle = true, honorShuffleExclusions = false)
        scope.runCurrent()
        assertThat(controller.session.value.queue.map { it.song.id }).containsExactly(1L, 2L)
    }

    @Test
    fun `skipToNext advances queue and prepares next song`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)

        val a = sampleSong(id = 1, durationMs = 10_000, uri = "content://a")
        val b = sampleSong(id = 2, durationMs = 10_000, uri = "content://b")
        queue.seedSongs(a, b)

        controller.playSong(a.id)
        scope.runCurrent()
        queue.addToQueue(b.id)
        scope.runCurrent()

        controller.skipToNext()
        scope.runCurrent()

        assertThat(engine.state.value.preparedUri).isEqualTo("content://b")
        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(2L)
    }

    @Test
    fun `skipToNext auto-continues into all-songs context`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val a = sampleSong(id = 1, durationMs = 10_000, uri = "content://a")
        val b = sampleSong(id = 2, durationMs = 10_000, uri = "content://b")
        queue.seedSongs(a, b)
        library.allSongs.value = listOf(a, b)
        val controller = controller(queue, engine, scope, library = library)

        controller.playSong(a.id)
        scope.runCurrent()
        controller.skipToNext()
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(2L)
        assertThat(controller.session.value.playbackState.contextType).isEqualTo(PlaybackContext.ALL_SONGS)
    }

    @Test
    fun `skipToNext does not auto-continue when setting is off`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val settings = FakeSettingsRepository()
        settings.put("playback.autoContinue", "false")
        val a = sampleSong(id = 1, durationMs = 10_000, uri = "content://a")
        val b = sampleSong(id = 2, durationMs = 10_000, uri = "content://b")
        queue.seedSongs(a, b)
        library.allSongs.value = listOf(a, b)
        val controller = controller(queue, engine, scope, library = library, settings = settings)

        controller.playSong(a.id)
        scope.runCurrent()
        controller.skipToNext()
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(1L)
    }

    @Test
    fun `playSongIds list context does not continue past the list`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val a = sampleSong(id = 1, durationMs = 10_000, uri = "content://a")
        val b = sampleSong(id = 2, durationMs = 10_000, uri = "content://b")
        queue.seedSongs(a, b)
        library.allSongs.value = listOf(a, b)
        val controller = controller(queue, engine, scope, library = library)

        controller.playSongIds(listOf(1L))
        scope.runCurrent()
        controller.skipToNext()
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(1L)
    }

    @Test
    fun `skipToNext records a skip listen and pause does not`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val listens = mockk<ListenRecorder>(relaxed = true)
        val controller = controller(queue, engine, scope, listenRecorder = listens)

        val a = sampleSong(id = 1, durationMs = 10_000, uri = "content://a")
        val b = sampleSong(id = 2, durationMs = 10_000, uri = "content://b")
        queue.seedSongs(a, b)
        controller.playSong(a.id)
        scope.runCurrent()
        queue.addToQueue(b.id)
        scope.runCurrent()
        controller.seekTo(3_000L)
        scope.runCurrent()
        clearMocks(listens, answers = false)

        controller.pause()
        scope.runCurrent()
        verify(exactly = 0) { listens.finish(any(), any(), any(), any(), any(), any(), any(), any(), any()) }

        controller.skipToNext()
        scope.runCurrent()
        verify {
            listens.finish(
                reason = ListenEndReason.SKIP,
                positionMs = any(),
                variantMode = any(),
                stemsAltered = any(),
                tempoAtPlay = any(),
                pitchAtPlay = any(),
                outputDeviceKey = any(),
                contextType = any(),
                contextId = any(),
            )
        }
    }

    @Test
    fun `stop records a pause-out listen without skippedAtMs`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val listens = mockk<ListenRecorder>(relaxed = true)
        val controller = controller(queue, engine, scope, listenRecorder = listens)

        val song = sampleSong(id = 1, durationMs = 30_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.seekTo(5_000L)
        scope.runCurrent()
        clearMocks(listens, answers = false)

        controller.stop()
        scope.runCurrent()
        verify {
            listens.finish(
                reason = ListenEndReason.STOP,
                positionMs = any(),
                variantMode = any(),
                stemsAltered = any(),
                tempoAtPlay = any(),
                pitchAtPlay = any(),
                outputDeviceKey = any(),
                contextType = any(),
                contextId = any(),
            )
        }
    }

    @Test
    fun `natural end records NATURAL not SKIP even when advancing the queue`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val listens = mockk<ListenRecorder>(relaxed = true)
        val controller = controller(queue, engine, scope, listenRecorder = listens)

        val a = sampleSong(id = 1, durationMs = 10_000, uri = "content://a")
        val b = sampleSong(id = 2, durationMs = 10_000, uri = "content://b")
        queue.seedSongs(a, b)
        controller.playSong(a.id)
        scope.runCurrent()
        queue.addToQueue(b.id)
        scope.runCurrent()
        clearMocks(listens, answers = false)

        controller.seekTo(10_000L)
        scope.runCurrent()
        // skipToNext from onTrackEnded still calls finish(SKIP); ListenRecorder no-ops that.
        verify {
            listens.finish(
                reason = ListenEndReason.NATURAL,
                positionMs = any(),
                variantMode = any(),
                stemsAltered = any(),
                tempoAtPlay = any(),
                pitchAtPlay = any(),
                outputDeviceKey = any(),
                contextType = any(),
                contextId = any(),
            )
        }
    }

    @Test
    fun `playSong begins a listen for the prepared song`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val listens = mockk<ListenRecorder>(relaxed = true)
        val controller = controller(queue, engine, scope, listenRecorder = listens)

        val song = sampleSong(id = 4, durationMs = 20_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()

        verify { listens.begin(songId = 4L, folderId = 1L, durationMs = any(), startedAt = any()) }
    }

    @Test
    fun `pause clears playWhenReady and stops engine`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)

        val song = sampleSong(id = 1, durationMs = 30_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        assertThat(engine.state.value.isPlaying).isTrue()

        controller.pause()
        scope.runCurrent()

        assertThat(engine.state.value.isPlaying).isFalse()
        assertThat(controller.session.value.playWhenReady).isFalse()
    }

    @Test
    fun `instrumental mode prepares the variant URI`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val controller = controller(queue, engine, scope, library)

        val song = sampleSong(id = 1, durationMs = 30_000, uri = "content://main")
        library.instrumentals[1] = "content://inst"
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()

        controller.setVariantMode(VariantMode.INST)
        scope.runCurrent()

        assertThat(engine.state.value.preparedUri).isEqualTo("content://inst")
    }

    @Test
    fun `missing instrumental falls back to main by default`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val controller = controller(queue, engine, scope, library)

        val song = sampleSong(id = 1, durationMs = 30_000, uri = "content://main")
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.setVariantMode(VariantMode.INST)
        scope.runCurrent()

        assertThat(engine.state.value.preparedUri).isEqualTo("content://main")
        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(1L)
    }

    @Test
    fun `missing instrumental auto-skips to the next song with an inst`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val settings = FakeSettingsRepository()
        settings.put("variants.missingBehavior", "skip")
        val controller = controller(queue, engine, scope, library, settings)

        val missing = sampleSong(id = 1, durationMs = 30_000, uri = "content://a")
        val hasInst = sampleSong(id = 2, durationMs = 30_000, uri = "content://b")
        library.instrumentals[2] = "content://b-inst"
        queue.seedSongs(missing, hasInst)
        controller.playSongIds(listOf(1L, 2L))
        scope.runCurrent()
        controller.setVariantMode(VariantMode.INST)
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(2L)
        assertThat(engine.state.value.preparedUri).isEqualTo("content://b-inst")
    }

    @Test
    fun `auto-skip with no variant in queue falls back to main`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val settings = FakeSettingsRepository()
        settings.put("variants.missingBehavior", "skip")
        val controller = controller(queue, engine, scope, library, settings)

        val song = sampleSong(id = 1, durationMs = 30_000, uri = "content://main")
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.setVariantMode(VariantMode.INST)
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(1L)
        assertThat(engine.state.value.preparedUri).isEqualTo("content://main")
    }

    @Test
    fun `stems mode opens stem lanes instead of the main file`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val controller = controller(queue, engine, scope, library)

        val song = sampleSong(id = 7, durationMs = 40_000, uri = "content://main")
        library.stems[7] = listOf(
            Stem(id = 1, stemSetId = 1, rawName = "drums", canonicalName = "Drums", docUri = "content://drums", durationMs = 40_000),
            Stem(id = 2, stemSetId = 1, rawName = "bass", canonicalName = "Bass", docUri = "content://bass", durationMs = 39_000),
        )
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()

        controller.setVariantMode(VariantMode.STEMS)
        scope.runCurrent()

        assertThat(engine.state.value.preparedUri).isEqualTo("stems:7")
        assertThat(engine.lastStemUris).containsExactly("content://drums", "content://bass").inOrder()
    }

    @Test
    fun `stems mode with no stems falls back to main`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val controller = controller(queue, engine, scope, library)

        val song = sampleSong(id = 3, durationMs = 20_000, uri = "content://main")
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()

        controller.setVariantMode(VariantMode.STEMS)
        scope.runCurrent()

        assertThat(engine.state.value.preparedUri).isEqualTo("content://main")
        assertThat(engine.lastStemUris).isEmpty()
    }

    @Test
    fun `variant switch keeps source position and does not advance the queue`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val controller = controller(queue, engine, scope, library)

        val song = sampleSong(id = 1, durationMs = 30_000, uri = "content://main")
        val other = sampleSong(id = 2, durationMs = 20_000, uri = "content://other")
        library.instrumentals[1] = "content://inst"
        queue.seedSongs(song, other)
        controller.playSong(song.id)
        scope.runCurrent()
        queue.addToQueue(other.id)
        scope.runCurrent()

        val currentId = controller.session.value.currentEntry?.queueItem?.id
        controller.seekTo(12_000L)
        scope.runCurrent()

        controller.setVariantMode(VariantMode.INST)
        scope.runCurrent()

        assertThat(engine.state.value.preparedUri).isEqualTo("content://inst")
        assertThat(engine.state.value.positionMs).isEqualTo(12_000L)
        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(1L)
        assertThat(controller.session.value.currentEntry?.queueItem?.id).isEqualTo(currentId)
        assertThat(controller.session.value.queue).hasSize(2)
        assertThat(engine.state.value.transitionComplete).isFalse()
    }

    @Test
    fun `stems variant swap keeps position on the same queue item`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val controller = controller(queue, engine, scope, library)

        val song = sampleSong(id = 9, durationMs = 50_000, uri = "content://main")
        library.stems[9] = listOf(
            Stem(id = 1, stemSetId = 1, rawName = "drums", canonicalName = "Drums", docUri = "content://drums", durationMs = 50_000),
            Stem(id = 2, stemSetId = 1, rawName = "vox", canonicalName = "Vocals", docUri = "content://vox", durationMs = 49_000),
        )
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.seekTo(8_000L)
        scope.runCurrent()

        controller.setVariantMode(VariantMode.STEMS)
        scope.runCurrent()

        assertThat(engine.state.value.preparedUri).isEqualTo("stems:9")
        assertThat(engine.lastStemUris).containsExactly("content://drums", "content://vox").inOrder()
        assertThat(engine.state.value.positionMs).isEqualTo(8_000L)
        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(9L)
        assertThat(engine.state.value.transitionComplete).isFalse()
    }

    @Test
    fun `mute on a stem zeros that lane gain`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val controller = controller(queue, engine, scope, library)

        val song = sampleSong(id = 4, durationMs = 10_000)
        library.stems[4] = listOf(
            Stem(id = 1, stemSetId = 1, rawName = "drums", canonicalName = "Drums", docUri = "content://drums", durationMs = 10_000),
            Stem(id = 2, stemSetId = 1, rawName = "vox", canonicalName = "Vocals", docUri = "content://vox", durationMs = 10_000),
        )
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.setVariantMode(VariantMode.STEMS)
        scope.runCurrent()

        controller.updateStemMix("Drums", StemMixRule(mute = true))
        scope.runCurrent()

        assertThat(engine.lastStemGains[0]).isEqualTo(0f)
        assertThat(engine.lastStemGains[1]).isEqualTo(1f)
    }

    @Test
    fun `drumless profile mutes drums and ignores missing stems`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val settings = FakeSettingsRepository()
        library.profiles.value = listOf(drumlessProfile())
        settings.put("variants.activeStemProfileId", "1")
        val controller = controller(queue, engine, scope, library, settings)

        val song = sampleSong(id = 4, durationMs = 10_000)
        library.stems[4] = listOf(
            Stem(id = 1, stemSetId = 1, rawName = "drums", canonicalName = "Drums", docUri = "content://drums", durationMs = 10_000),
            Stem(id = 2, stemSetId = 1, rawName = "vox", canonicalName = "Vocals", docUri = "content://vox", durationMs = 10_000),
            Stem(id = 3, stemSetId = 1, rawName = "gtr", canonicalName = "Guitar", docUri = "content://gtr", durationMs = 10_000),
        )
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.setVariantMode(VariantMode.STEMS)
        scope.runCurrent()

        assertThat(engine.lastStemGains[0]).isEqualTo(0f)
        assertThat(engine.lastStemGains[1]).isEqualTo(1f)
        assertThat(engine.lastStemGains[2]).isEqualTo(1f)
        assertThat(controller.stemMix.value.altered).isTrue()
    }

    @Test
    fun `saved mix overrides drumless mute`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val settings = FakeSettingsRepository()
        library.profiles.value = listOf(drumlessProfile())
        settings.put("variants.activeStemProfileId", "1")
        library.savedMixes[4] = SavedMix(
            songId = 4,
            mix = StemProfile.rulesToJson(mapOf("Drums" to StemMixRule(mute = false, gainDb = -6f))),
            masterDb = 0f,
        )
        val controller = controller(queue, engine, scope, library, settings)

        val song = sampleSong(id = 4, durationMs = 10_000)
        library.stems[4] = listOf(
            Stem(id = 1, stemSetId = 1, rawName = "drums", canonicalName = "Drums", docUri = "content://drums", durationMs = 10_000),
            Stem(id = 2, stemSetId = 1, rawName = "vox", canonicalName = "Vocals", docUri = "content://vox", durationMs = 10_000),
        )
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.setVariantMode(VariantMode.STEMS)
        scope.runCurrent()

        assertThat(engine.lastStemGains[0]).isGreaterThan(0.50f)
        assertThat(engine.lastStemGains[0]).isLessThan(0.51f)
        assertThat(engine.lastStemGains[1]).isEqualTo(1f)
    }

    @Test
    fun `always-flat ignores saved mix but keeps profile`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val settings = FakeSettingsRepository()
        library.profiles.value = listOf(drumlessProfile())
        settings.put("variants.activeStemProfileId", "1")
        settings.put("variants.enterStemsState", "always_flat")
        library.savedMixes[4] = SavedMix(
            songId = 4,
            mix = StemProfile.rulesToJson(mapOf("Drums" to StemMixRule(mute = false), "Vocals" to StemMixRule(mute = true))),
        )
        val controller = controller(queue, engine, scope, library, settings)

        val song = sampleSong(id = 4, durationMs = 10_000)
        library.stems[4] = listOf(
            Stem(id = 1, stemSetId = 1, rawName = "drums", canonicalName = "Drums", docUri = "content://drums", durationMs = 10_000),
            Stem(id = 2, stemSetId = 1, rawName = "vox", canonicalName = "Vocals", docUri = "content://vox", durationMs = 10_000),
        )
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.setVariantMode(VariantMode.STEMS)
        scope.runCurrent()

        assertThat(engine.lastStemGains[0]).isEqualTo(0f)
        assertThat(engine.lastStemGains[1]).isEqualTo(1f)
    }

    @Test
    fun `reset flat overrides active profile until song change`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        val settings = FakeSettingsRepository()
        library.profiles.value = listOf(drumlessProfile())
        settings.put("variants.activeStemProfileId", "1")
        val controller = controller(queue, engine, scope, library, settings)

        val song = sampleSong(id = 4, durationMs = 10_000)
        library.stems[4] = listOf(
            Stem(id = 1, stemSetId = 1, rawName = "drums", canonicalName = "Drums", docUri = "content://drums", durationMs = 10_000),
            Stem(id = 2, stemSetId = 1, rawName = "vox", canonicalName = "Vocals", docUri = "content://vox", durationMs = 10_000),
        )
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.setVariantMode(VariantMode.STEMS)
        scope.runCurrent()
        controller.resetStemMix()
        scope.runCurrent()

        assertThat(engine.lastStemGains[0]).isEqualTo(1f)
        assertThat(engine.lastStemGains[1]).isEqualTo(1f)
    }

    @Test
    fun `speed trainer scripted run steps then completes and continues`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        val controller = controller(queue, engine, scope, practice = practice)

        val song = sampleSong(id = 1, durationMs = 10_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()

        controller.startSpeedTrainer(
            SpeedTrainer.Config(startPct = 50, incrementPct = 10, passesPerStep = 1, targetPct = 70),
        )
        scope.runCurrent()
        assertThat(practice.state.value.speedPct).isEqualTo(50)
        assertThat(controller.speedTrainer.value.run.running).isTrue()

        controller.seekTo(10_000L)
        scope.runCurrent()
        assertThat(practice.state.value.speedPct).isEqualTo(60)
        assertThat(engine.state.value.positionMs).isEqualTo(0L)
        assertThat(controller.speedTrainer.value.run.completed).isFalse()

        controller.seekTo(10_000L)
        scope.runCurrent()
        assertThat(practice.state.value.speedPct).isEqualTo(70)
        assertThat(controller.speedTrainer.value.run.completed).isTrue()
        assertThat(controller.speedTrainer.value.run.running).isTrue()
        assertThat(engine.state.value.isPlaying).isTrue()
    }

    @Test
    fun `speed trainer stop-on-complete pauses at target`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        val controller = controller(queue, engine, scope, practice = practice)

        val song = sampleSong(id = 1, durationMs = 8_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.startSpeedTrainer(
            SpeedTrainer.Config(
                startPct = 90,
                incrementPct = 10,
                passesPerStep = 1,
                targetPct = 100,
                onComplete = SpeedTrainer.OnComplete.STOP,
            ),
        )
        scope.runCurrent()
        controller.seekTo(8_000L)
        scope.runCurrent()

        assertThat(practice.state.value.speedPct).isEqualTo(100)
        assertThat(controller.speedTrainer.value.run.completed).isTrue()
        assertThat(controller.speedTrainer.value.run.running).isFalse()
        assertThat(engine.state.value.isPlaying).isFalse()
    }

    @Test
    fun `active loop wraps before song end and counts a trainer pass`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        practice.loops.value = listOf(
            PracticeLoop(id = 7, songId = 1, name = "A-B", startMs = 0, endMs = 2_000, position = 0),
        )
        practice.state.value = PracticeState(songId = 1, activeLoopId = 7)
        val controller = controller(queue, engine, scope, practice = practice)

        val song = sampleSong(id = 1, durationMs = 20_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.startSpeedTrainer(
            SpeedTrainer.Config(startPct = 70, incrementPct = 2, passesPerStep = 1, targetPct = 100),
        )
        scope.runCurrent()
        controller.seekTo(2_000L)
        scope.runCurrent()

        assertThat(engine.state.value.positionMs).isEqualTo(0L)
        assertThat(practice.state.value.speedPct).isEqualTo(72)
        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(1L)
    }

    @Test
    fun `finite loop count wraps N minus 1 times then deactivates`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        practice.loops.value = listOf(
            PracticeLoop(
                id = 7,
                songId = 1,
                name = "A-B",
                startMs = 0,
                endMs = 2_000,
                playCount = 2,
                position = 0,
            ),
        )
        practice.state.value = PracticeState(songId = 1, activeLoopId = 7)
        val controller = controller(queue, engine, scope, practice = practice)

        val song = sampleSong(id = 1, durationMs = 20_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()

        controller.seekTo(2_000L)
        scope.runCurrent()
        assertThat(engine.state.value.positionMs).isEqualTo(0L)
        assertThat(practice.state.value.activeLoopId).isEqualTo(7L)

        controller.seekTo(2_000L)
        scope.runCurrent()
        assertThat(engine.state.value.positionMs).isEqualTo(2_000L)
        assertThat(practice.state.value.activeLoopId).isNull()
    }

    @Test
    fun `active loop is pushed to the engine in source time`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        practice.loops.value = listOf(
            PracticeLoop(id = 7, songId = 1, name = "A-B", startMs = 500, endMs = 2_500, position = 0),
        )
        practice.state.value = PracticeState(songId = 1, activeLoopId = 7)
        val controller = controller(queue, engine, scope, practice = practice)

        val song = sampleSong(id = 1, durationMs = 20_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()

        assertThat(engine.lastLoopStartMs).isEqualTo(500L)
        assertThat(engine.lastLoopEndMs).isEqualTo(2_500L)
    }

    @Test
    fun `engine wrap count increments trainer without a host seek past the end`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        practice.loops.value = listOf(
            PracticeLoop(id = 7, songId = 1, name = "A-B", startMs = 0, endMs = 2_000, position = 0),
        )
        practice.state.value = PracticeState(songId = 1, activeLoopId = 7)
        val controller = controller(queue, engine, scope, practice = practice)

        val song = sampleSong(id = 1, durationMs = 20_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.startSpeedTrainer(
            SpeedTrainer.Config(startPct = 70, incrementPct = 2, passesPerStep = 1, targetPct = 100),
        )
        scope.runCurrent()
        controller.seekTo(1_900L)
        scope.runCurrent()
        dispatcher.scheduler.advanceTimeBy(300)
        scope.runCurrent()

        assertThat(engine.state.value.positionMs).isEqualTo(0L)
        assertThat(engine.state.value.loopWrapCount).isEqualTo(1L)
        assertThat(practice.state.value.speedPct).isEqualTo(72)
    }

    @Test
    fun `jump back seeks by the configured seconds`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)

        val song = sampleSong(id = 1, durationMs = 30_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.seekTo(12_000L)
        scope.runCurrent()
        controller.jumpBack()
        scope.runCurrent()

        assertThat(engine.state.value.positionMs).isEqualTo(7_000L)
    }

    @Test
    fun `channel isolation overlay is pushed on play`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        practice.state.value = PracticeState(songId = 1, channelIso = PracticeState.ISO_LEFT, metronomeOn = true, bpm = 100f)
        val controller = controller(queue, engine, scope, practice = practice)

        val song = sampleSong(id = 1, durationMs = 10_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()

        assertThat(engine.lastChannelIso).isEqualTo(PracticeState.ISO_LEFT)
        assertThat(engine.lastMetronomeOn).isTrue()
        assertThat(engine.lastBpm).isWithin(0.1f).of(100f)
    }

    @Test
    fun `practice memory on restores overlay when the song is loaded`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        practice.state.value = PracticeState(
            songId = 1,
            speedPct = 75,
            pitchSemitones = 2,
            trimDb = -3f,
            channelIso = PracticeState.ISO_RIGHT,
            bpm = 96f,
        )
        val controller = controller(queue, engine, scope, practice = practice)

        queue.seedSongs(sampleSong(id = 1, durationMs = 10_000))
        controller.playSong(1)
        scope.runCurrent()

        assertThat(engine.lastDsp?.tempoRatio).isWithin(0.01f).of(0.75f)
        assertThat(engine.lastDsp?.pitchSemitones).isWithin(0.01f).of(2f)
        assertThat(engine.lastDsp?.trimDb).isWithin(0.01f).of(-3f)
        assertThat(engine.lastChannelIso).isEqualTo(PracticeState.ISO_RIGHT)
        assertThat(engine.lastBpm).isWithin(0.1f).of(96f)
    }

    @Test
    fun `practice memory off ignores stored overlay and does not persist tweaks`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        val settings = FakeSettingsRepository()
        settings.put("practice.memory", "false")
        practice.state.value = PracticeState(songId = 1, speedPct = 50, channelIso = PracticeState.ISO_LEFT)
        val controller = controller(queue, engine, scope, settings = settings, practice = practice)

        queue.seedSongs(sampleSong(id = 1, durationMs = 10_000))
        controller.playSong(1)
        scope.runCurrent()

        assertThat(engine.lastDsp?.tempoRatio).isWithin(0.01f).of(1f)
        assertThat(engine.lastChannelIso).isEqualTo(PracticeState.ISO_BOTH)

        controller.setPracticeSpeed(1, 80)
        scope.runCurrent()
        assertThat(engine.lastDsp?.tempoRatio).isWithin(0.01f).of(0.80f)
        assertThat(practice.state.value.speedPct).isEqualTo(50)
    }

    @Test
    fun `practice memory round-trips overlay across songs`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        val controller = controller(queue, engine, scope, practice = practice)

        queue.seedSongs(
            sampleSong(id = 1, durationMs = 10_000),
            sampleSong(id = 2, durationMs = 8_000),
        )
        controller.playSong(1)
        scope.runCurrent()
        controller.setPracticeSpeed(1, 75)
        controller.setPracticePitch(1, 2)
        scope.runCurrent()

        controller.playSong(2)
        scope.runCurrent()
        assertThat(engine.lastDsp?.tempoRatio).isWithin(0.01f).of(1f)

        controller.playSong(1)
        scope.runCurrent()
        assertThat(engine.lastDsp?.tempoRatio).isWithin(0.01f).of(0.75f)
        assertThat(engine.lastDsp?.pitchSemitones).isWithin(0.01f).of(2f)
    }

    @Test
    fun `reapplyDsp applies a live settings change and keeps the practice tempo`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        val settings = FakeSettingsRepository()
        val controller = controller(queue, engine, scope, settings = settings, practice = practice)

        queue.seedSongs(sampleSong(id = 1, durationMs = 10_000))
        controller.playSong(1)
        scope.runCurrent()
        controller.setPracticeSpeed(1, 75)
        scope.runCurrent()
        assertThat(engine.lastDsp?.limiterOn).isTrue()

        settings.put("audio.limiter", "false")
        scope.launch { controller.reapplyDsp() }
        scope.runCurrent()

        assertThat(engine.lastDsp?.limiterOn).isFalse()
        assertThat(engine.lastDsp?.tempoRatio).isWithin(0.01f).of(0.75f)
    }

    @Test
    fun `clear practice wipes overlay loops and mix`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        val library = FakeLibraryRepository()
        practice.state.value = PracticeState(songId = 1, speedPct = 80, notes = "solo")
        practice.loops.value = listOf(
            PracticeLoop(id = 3, songId = 1, name = "A-B", startMs = 0, endMs = 1_000, position = 0),
        )
        library.savedMixes[1] = SavedMix(songId = 1, mix = "{}", masterDb = -2f)
        val controller = controller(queue, engine, scope, library = library, practice = practice)

        queue.seedSongs(sampleSong(id = 1, durationMs = 10_000))
        controller.playSong(1)
        scope.runCurrent()
        controller.clearPractice(1)
        scope.runCurrent()

        assertThat(practice.state.value.speedPct).isEqualTo(100)
        assertThat(practice.state.value.notes).isEmpty()
        assertThat(practice.loops.value).isEmpty()
        assertThat(library.savedMixes[1]).isNull()
        assertThat(engine.lastDsp?.tempoRatio).isWithin(0.01f).of(1f)
    }

    @Test
    fun `Play Next advances X then Y after current B`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)
        queue.seedSongs(*(1L..5L).map { sampleSong(it,30_000) }.toTypedArray())
        controller.playSongIds(listOf(1,2,3));scope.runCurrent()
        controller.skipToNext();scope.runCurrent()
        queue.playNext(4);queue.playNext(5);scope.runCurrent()
        assertThat(controller.session.value.queue.map { it.song.id }).containsExactly(1L,2L,4L,5L,3L).inOrder()
        controller.skipToNext();scope.runCurrent();assertThat(controller.session.value.currentSong?.id).isEqualTo(4)
        controller.skipToNext();scope.runCurrent();assertThat(controller.session.value.currentSong?.id).isEqualTo(5)
    }

    @Test
    fun `natural adoption keeps the final duplicate queue identity`() = runTest {
        val dispatcher=StandardTestDispatcher();val scope=TestScope(dispatcher)
        val queue=FakeQueueRepository();val engine=SimulatedAudioEngine(scope)
        val controller=controller(queue,engine,scope)
        queue.seedSongs(sampleSong(1,1000),sampleSong(2,1000))
        controller.playSongIds(listOf(1,2,1));scope.runCurrent()
        val finalId=controller.session.value.queue.last().queueItem.id
        controller.skipToNext();scope.runCurrent()
        dispatcher.scheduler.advanceTimeBy(1100);scope.runCurrent()
        assertThat(controller.session.value.currentEntry?.queueItem?.id).isEqualTo(finalId)
        assertThat(controller.session.value.currentSong?.id).isEqualTo(1)
    }

    @Test
    fun `failed incoming variant preserves healthy audio and previous mode`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val failing = object : AudioEngine by engine {
            override suspend fun prepareNext(uri: String, durationMs: Long, startPositionMs: Long) { throw java.io.IOException("denied") }
        }
        val library = FakeLibraryRepository();library.instrumentals[1]="content://bad"
        val controller=controller(queue,failing,scope,library)
        queue.seedSongs(sampleSong(1,30_000));controller.playSong(1);scope.runCurrent()
        controller.setVariantMode(VariantMode.INST);scope.runCurrent()
        assertThat(engine.state.value.preparedUri).isEqualTo("content://song/1")
        assertThat(engine.state.value.isPlaying).isTrue()
        assertThat(controller.session.value.playbackState.variantMode).isEqualTo(VariantMode.MAIN)
    }

    @Test
    fun `failed variant keeps paused current graph available for resume`() = runTest {
        val scope=TestScope(StandardTestDispatcher());val queue=FakeQueueRepository();val engine=SimulatedAudioEngine(scope)
        val failing=object : AudioEngine by engine {
            override suspend fun prepareNext(uri: String, durationMs: Long, startPositionMs: Long) { throw java.io.IOException("denied") }
        }
        val library=FakeLibraryRepository();library.instrumentals[1]="content://bad"
        val controller=controller(queue,failing,scope,library)
        queue.seedSongs(sampleSong(1,30_000));controller.playSong(1);scope.runCurrent()
        controller.pause();scope.runCurrent();controller.setVariantMode(VariantMode.INST);scope.runCurrent()
        assertThat(engine.state.value.preparedUri).isEqualTo("content://song/1")
        assertThat(engine.state.value.isPlaying).isFalse()
        assertThat(controller.session.value.playbackState.variantMode).isEqualTo(VariantMode.MAIN)
        controller.play();scope.runCurrent();assertThat(engine.state.value.isPlaying).isTrue()
    }

    @Test
    fun `missing selection releases previous audio instead of relabeling it`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository();val engine=SimulatedAudioEngine(scope)
        val controller=controller(queue,engine,scope)
        queue.seedSongs(sampleSong(1,30_000),sampleSong(2,30_000).copy(missing=true))
        controller.playSong(1);scope.runCurrent();controller.playSong(2);scope.runCurrent()
        assertThat(engine.state.value.preparedUri).isNull()
        assertThat(engine.state.value.isPlaying).isFalse()
    }

    private fun drumlessProfile() = StemProfile(
        id = 1,
        name = "Drumless",
        rules = StemProfile.rulesToJson(mapOf("Drums" to StemMixRule(mute = true))),
        builtIn = true,
    )

    private fun sampleSong(id: Long, durationMs: Long, uri: String = "content://song/$id") = Song(
        id = id,
        folderId = 1,
        normKey = "key/$id",
        fileName = "song$id.flac",
        docUri = uri,
        title = "Song $id",
        artist = "Artist",
        albumArtist = null,
        album = "Album",
        durationMs = durationMs,
        addedAt = 0,
        fileMtime = 0,
        fileSize = 0,
    )

    /**
     * In-memory queue for controller tests — avoids Room/Robolectric so pure Jupiter can run
     * the transport logic.
     */
    private class FakeQueueRepository : QueueRepository {
        private val songs = linkedMapOf<Long, Song>()
        private val items = MutableStateFlow<List<QueueItem>>(emptyList())
        private val playback = MutableStateFlow(PlaybackState())
        private var nextId = 1L
        private var queueRevision = 0L

        fun seedSongs(vararg song: Song) {
            song.forEach { songs[it.id] = it }
        }

        override fun observeQueue(): Flow<List<QueueItem>> = items

        override fun observeQueueWithSongs(): Flow<List<QueueEntry>> = items.map { list ->
            list.mapNotNull { item -> songs[item.songId]?.let { QueueEntry(item, it) } }
        }

        override fun observePlaybackState(): Flow<PlaybackState> = playback

        override suspend fun playNext(songId: Long) {
            val current = items.value.toMutableList()
            var insertIndex = current.indexOfFirst { it.id == playback.value.currentQueueItemId } + 1
            while (insertIndex < current.size && current[insertIndex].source == QueueItemSource.PLAY_NEXT) insertIndex++
            current.add(insertIndex, newItem(songId, QueueItemSource.PLAY_NEXT))
            persist(current)
        }

        override suspend fun addToQueue(songId: Long) {
            persist(items.value + newItem(songId, QueueItemSource.APPEND))
        }

        override suspend fun playNow(songId: Long) {
            val current = items.value.toMutableList()
            current.add(0, newItem(songId, QueueItemSource.PLAY_NEXT))
            persist(current)
            setCurrentItem(items.value.first().id, positionMs = 0)
        }

        override suspend fun remove(queueItemId: Long) {
            persist(items.value.filterNot { it.id == queueItemId })
        }

        override suspend fun removeForUndo(queueItemId: Long): dev.trackforge.player.core.data.RemovedQueueItem? {
            val item = items.value.firstOrNull { it.id == queueItemId } ?: return null
            remove(queueItemId)
            return dev.trackforge.player.core.data.RemovedQueueItem(item, queueRevision)
        }

        override suspend fun restoreRemoved(removal: dev.trackforge.player.core.data.RemovedQueueItem): Boolean {
            if (removal.revision != queueRevision || items.value.any { it.id == removal.item.id }) return false
            val restored = items.value.toMutableList()
            restored.add(removal.item.position.coerceIn(0, restored.size), removal.item)
            persist(restored)
            return true
        }

        override suspend fun move(fromPosition: Int, toPosition: Int) = Unit
        override suspend fun moveItem(itemId: Long, targetId: Long) = Unit
        override suspend fun replaceQueue(songIds: List<Long>, contextType: String?, contextId: String?) {
            persist(songIds.map { newItem(it, QueueItemSource.APPEND) })
            playback.update { it.copy(currentQueueItemId = items.value.firstOrNull()?.id,
                positionMs = 0, contextType = contextType, contextId = contextId) }
        }

        override suspend fun clear() {
            items.value = emptyList()
            queueRevision++
        }

        override suspend fun setShuffleMode(mode: ShuffleMode) {
            playback.update { it.copy(shuffleMode = mode) }
        }

        override suspend fun setRepeatMode(mode: RepeatMode) {
            playback.update { it.copy(repeatMode = mode) }
        }

        override suspend fun updatePosition(expectedItemId: Long, positionMs: Long) { if (playback.value.currentQueueItemId == expectedItemId) playback.update { it.copy(positionMs = positionMs) } }

        override suspend fun setCurrentItem(queueItemId: Long?, positionMs: Long) {
            playback.update { it.copy(currentQueueItemId = queueItemId, positionMs = positionMs) }
        }

        override suspend fun setVariantMode(mode: VariantMode) {
            playback.update { it.copy(variantMode = mode) }
        }

        override suspend fun setContext(contextType: String?, contextId: String?) {
            playback.update { it.copy(contextType = contextType, contextId = contextId) }
        }

        private fun newItem(songId: Long, source: QueueItemSource) = QueueItem(
            id = nextId++,
            songId = songId,
            position = 0,
            source = source,
            addedAt = 0,
        )

        private fun persist(list: List<QueueItem>) {
            items.value = list.mapIndexed { index, item -> item.copy(position = index) }
            queueRevision++
        }
    }

    /** Registry defaults only — enough for prepare-time DSP config. */
    private class FakeSettingsRepository : SettingsRepository {
        private val values = MutableStateFlow(
            mapOf(
                "audio.replayGainMode" to "smart",
                "audio.r128Support" to "true",
                "audio.rgPreampDb" to "0",
                "audio.noRgPreampDb" to "0",
                "audio.bitDepth" to "auto",
                "audio.clipProtection" to "true",
                "eq.enabled" to "false",
                "audio.limiter" to "true",
                "audio.limiterCeilingDb" to "-0.5",
                "audio.dither" to "true",
                "playback.gapless" to "true",
                "playback.crossfadeManualSec" to "0",
                "playback.crossfadeShuffleSec" to "0",
                "playback.crossfadeNaturalSec" to "0",
                "playback.skipCrossfadeGapless" to "true",
                "variants.enterStemsState" to "saved_else_flat",
                "variants.activeStemProfileId" to "",
                "variants.switchCrossfadeMs" to "30",
                "practice.countInBars" to "0",
                "practice.jumpBackSec" to "5",
                "practice.metronomeVolume" to "80",
                "practice.tapTempoSavesBpm" to "true",
            ),
        )

        fun put(key: String, value: String) {
            values.update { it + (key to value) }
        }

        override fun observeValue(key: String): Flow<String> =
            values.map { it[key] ?: "" }

        override suspend fun setValue(key: String, value: String) {
            put(key, value)
        }

        override val instrumentalSuffixes: Flow<List<String>> = flowOf(emptyList())
        override val stemsSuffixes: Flow<List<String>> = flowOf(emptyList())
        override val lenientIgnoreLeadingTrackNumbers: Flow<Boolean> = flowOf(false)
        override val respectNoMedia: Flow<Boolean> = flowOf(true)
        override val ignorePatterns: Flow<List<String>> = flowOf(emptyList())
        override val minimumDurationFilterEnabled: Flow<Boolean> = flowOf(false)
        override val minimumDurationSeconds: Flow<Int> = flowOf(0)
        override val preferCueSplit: Flow<Boolean> = flowOf(true)
        override val hideCueSource: Flow<Boolean> = flowOf(true)
        override val statsCountThresholdPercent: Flow<Int> = flowOf(50)
        override val statsCountThresholdMinutes: Flow<Int> = flowOf(4)

        override suspend fun setInstrumentalSuffixes(value: List<String>) = Unit
        override suspend fun setStemsSuffixes(value: List<String>) = Unit
        override suspend fun setLenientIgnoreLeadingTrackNumbers(value: Boolean) = Unit
        override suspend fun setRespectNoMedia(value: Boolean) = Unit
        override suspend fun setIgnorePatterns(value: List<String>) = Unit
        override suspend fun setMinimumDurationFilterEnabled(value: Boolean) = Unit
        override suspend fun setMinimumDurationSeconds(value: Int) = Unit
        override suspend fun setPreferCueSplit(value: Boolean) = Unit
        override suspend fun setHideCueSource(value: Boolean) = Unit
        override suspend fun setStatsCountThresholdPercent(value: Int) = Unit
        override suspend fun setStatsCountThresholdMinutes(value: Int) = Unit
    }

    private class FakePracticeRepository : PracticeRepository {
        val state = MutableStateFlow(PracticeState(songId = 0))
        val loops = MutableStateFlow<List<PracticeLoop>>(emptyList())
        private val stored = mutableMapOf<Long, PracticeState>()

        override fun observeLoops(songId: Long) = loops
        override fun observeMarkers(songId: Long) = flowOf(emptyList<PracticeMarker>())
        override fun observeState(songId: Long) = state.map {
            stored[songId]
                ?: it.takeIf { s -> s.songId == songId || s.songId == 0L }?.copy(songId = songId)
                ?: PracticeState(songId = songId)
        }
        override suspend fun addLoop(
            songId: Long,
            name: String,
            startMs: Long,
            endMs: Long,
            speedPct: Int,
            playCount: Int,
            colorArgb: Int,
        ) = 0L
        override suspend fun updateLoop(songId: Long, loopId: Long, name: String, startMs: Long, endMs: Long, speedPct: Int) = Unit
        override suspend fun setLoopPlayCount(songId: Long, loopId: Long, playCount: Int) {
            loops.update { list -> list.map { if (it.id == loopId) it.copy(playCount = playCount) else it } }
        }
        override suspend fun setLoopColor(songId: Long, loopId: Long, colorArgb: Int) {
            loops.update { list -> list.map { if (it.id == loopId) it.copy(colorArgb = colorArgb) else it } }
        }
        override suspend fun setLoopName(songId: Long, loopId: Long, name: String) {
            loops.update { list -> list.map { if (it.id == loopId) it.copy(name = name) else it } }
        }
        override suspend fun removeLoop(songId: Long, loopId: Long) = Unit
        override suspend fun addMarker(songId: Long, label: String, positionMs: Long, colorArgb: Int) = 0L
        override suspend fun setMarkerColor(songId: Long, markerId: Long, colorArgb: Int) = Unit
        override suspend fun setMarkerLabel(songId: Long, markerId: Long, label: String) = Unit
        override suspend fun removeMarker(songId: Long, markerId: Long) = Unit
        override suspend fun setActiveLoop(songId: Long, loopId: Long?) {
            state.update { it.copy(songId = songId, activeLoopId = loopId) }
        }
        override suspend fun setSpeed(songId: Long, speedPct: Int) {
            state.update { it.copy(songId = songId, speedPct = speedPct) }
        }
        override suspend fun setPitch(songId: Long, semitones: Int, cents: Int) = Unit
        override suspend fun setFormantPreserve(songId: Long, preserve: Boolean) = Unit
        override suspend fun setLastPosition(songId: Long, positionMs: Long) {
            val next = (stored[songId] ?: PracticeState(songId = songId)).copy(lastPositionMs = positionMs)
            stored[songId] = next
            state.value = next
        }
        override suspend fun setBpm(songId: Long, bpm: Float, downbeatOffsetMs: Long) {
            state.update { it.copy(songId = songId, bpm = bpm, downbeatOffsetMs = downbeatOffsetMs) }
        }
        override suspend fun setTimeSignature(songId: Long, numerator: Int, denominator: Int) {
            state.update { it.copy(timeSigNum = numerator, timeSigDen = denominator) }
        }
        override suspend fun setTrimDb(songId: Long, trimDb: Float) {
            state.update { it.copy(trimDb = trimDb) }
        }
        override suspend fun setNotes(songId: Long, notes: String) {
            state.update { it.copy(notes = notes) }
        }
        override suspend fun setChannelIso(songId: Long, channelIso: Int) {
            state.update { it.copy(channelIso = channelIso) }
        }
        override suspend fun setMetronomeOn(songId: Long, on: Boolean) {
            state.update { it.copy(metronomeOn = on) }
        }
        override suspend fun upsertState(value: PracticeState) {
            stored[value.songId] = value
            state.value = value
        }
        override suspend fun clearSong(songId: Long) {
            stored.remove(songId)
            loops.value = loops.value.filterNot { it.songId == songId }
            state.value = PracticeState(songId = songId)
        }
    }

    private class FakeLibraryRepository : LibraryRepository {
        val instrumentals = mutableMapOf<Long, String>()
        val stems = mutableMapOf<Long, List<Stem>>()
        val favorites = mutableMapOf<Long, Boolean>()
        val savedMixes = mutableMapOf<Long, SavedMix>()
        val profiles = MutableStateFlow<List<StemProfile>>(emptyList())

        override fun observeRoots() = flowOf(emptyList<dev.trackforge.player.core.model.Root>())
        override fun observeFoldersInRoot(rootId: Long) = flowOf(emptyList<dev.trackforge.player.core.model.Folder>())
        val folders = MutableStateFlow<List<dev.trackforge.player.core.model.Folder>>(emptyList())
        val allSongs = MutableStateFlow<List<Song>>(emptyList())

        override fun observeAllFolders() = folders
        override fun observeAllSongs() = allSongs
        override fun observeSongsInFolder(folderId: Long) = flowOf(emptyList<Song>())
        override fun observeVariants(songId: Long) = flowOf(
            instrumentals[songId]?.let {
                listOf(Variant(songId = songId, type = VariantType.INSTRUMENTAL, docUri = it))
            } ?: emptyList(),
        )
        override fun observeStemSet(songId: Long) = flowOf(null)
        override fun observeStems(stemSetId: Long) = flowOf(emptyList<Stem>())
        override fun observeStemRegistry() = flowOf(emptyList<dev.trackforge.player.core.model.StemRegistryEntry>())
        override fun observeSavedMix(songId: Long) = flowOf(savedMixes[songId])
        override fun observeStemProfiles() = profiles
        override suspend fun saveMix(mix: SavedMix) {
            savedMixes[mix.songId] = mix
        }
        override suspend fun deleteMix(songId: Long) {
            savedMixes.remove(songId)
        }
        override suspend fun upsertStemProfile(profile: StemProfile): Long {
            val assigned = if (profile.id == 0L) (profiles.value.maxOfOrNull { it.id } ?: 0L) + 1 else profile.id
            val stored = profile.copy(id = assigned)
            profiles.value = profiles.value.filterNot { it.id == assigned } + stored
            return assigned
        }
        override suspend fun deleteStemProfile(id: Long) {
            profiles.value = profiles.value.filterNot { it.id == id }
        }
        override suspend fun addRoot(root: dev.trackforge.player.core.model.Root) = 0L
        override suspend fun deleteRoot(rootId: Long) = Unit
        override suspend fun deleteSongFile(songId: Long) = false
        override suspend fun updateFolder(folder: dev.trackforge.player.core.model.Folder) = Unit
        override suspend fun stemsForSong(songId: Long) = stems[songId] ?: emptyList()
        override suspend fun instrumentalUri(songId: Long) = instrumentals[songId]
        override suspend fun savedMixForSong(songId: Long) = savedMixes[songId]
        override suspend fun setFavorite(songId: Long, favorite: Boolean) {
            favorites[songId] = favorite
        }
        override suspend fun setRating(songId: Long, rating: Int) = Unit
    }
}
