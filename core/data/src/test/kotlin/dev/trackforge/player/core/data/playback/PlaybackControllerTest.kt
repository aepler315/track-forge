package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.QueueOps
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
import dev.trackforge.player.core.common.SleepTimer
import dev.trackforge.player.core.common.SpeedTrainer
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeMarker
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.data.output.AudioRouteMonitor
import dev.trackforge.player.core.data.output.OutputGainMixer
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.data.output.PlaybackDspBuilder
import dev.trackforge.player.core.data.stats.ListenEndReason
import dev.trackforge.player.core.data.stats.ListenRecorder
import dev.trackforge.player.core.data.scan.RootRecovery
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.launch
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
        rootRecovery: RootRecovery = RootRecovery.None,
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
            listenRecorder, scope, rootRecovery,
        )
    }

    // --- §9.1 R9.1-04 remote seekTo(index) navigation (BN-260) ---

    private fun navigationRig(): Triple<TestScope, FakeQueueRepository, PlaybackController> {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)
        queue.seedSongs(*(1L..5L).map { sampleSong(id = it, durationMs = 60_000) }.toTypedArray())
        // Context [1 (current), 2, 3, 4] with Play Next 5 after the current row.
        kotlinx.coroutines.runBlocking {
            queue.startContext(listOf(1L, 2L, 3L, 4L))
            queue.playNext(5L)
        }
        controller.play()
        scope.runCurrent()
        return Triple(scope, queue, controller)
    }

    private fun rowOf(controller: PlaybackController, songId: Long): Long =
        controller.session.value.queue.first { it.song.id == songId }.queueItem.id

    @Test
    fun `seekTo a context row keeps the explicit queue up next and moves the cursor`() = runTest {
        val (scope, _, controller) = navigationRig()
        assertThat(fromCurrent(controller)).containsExactly(1L, 5L, 2L, 3L, 4L).inOrder()

        controller.seekToQueueItem(rowOf(controller, 3L))
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(3L)
        // The skipped context row 2 is history now; the Play Next row is still next.
        assertThat(controller.session.value.queue.map { it.song.id }).containsExactly(1L, 2L, 3L, 5L, 4L).inOrder()
        assertThat(fromCurrent(controller)).containsExactly(3L, 5L, 4L).inOrder()
    }

    @Test
    fun `seekTo a history row replays it without reordering`() = runTest {
        val (scope, _, controller) = navigationRig()
        controller.seekToQueueItem(rowOf(controller, 2L))
        scope.runCurrent()
        val order = controller.session.value.queue.map { it.song.id }

        controller.seekToQueueItem(rowOf(controller, 1L))
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(1L)
        assertThat(controller.session.value.queue.map { it.song.id }).isEqualTo(order)
    }

    @Test
    fun `seekTo with a position prepares the row at that position`() = runTest {
        val (scope, _, controller) = navigationRig()
        controller.seekToQueueItem(rowOf(controller, 4L), positionMs = 15_000L)
        scope.runCurrent()
        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(4L)
        assertThat(controller.session.value.positionMs).isAtLeast(15_000L)
    }

    @Test
    fun `navigation order is pure and only changes for a forward jump onto a context row`() {
        fun row(id: Long, source: QueueItemSource) = QueueItem(id, id, id.toInt(), source)
        val rows = listOf(
            row(1, QueueItemSource.CONTEXT), row(2, QueueItemSource.PLAY_NEXT), row(3, QueueItemSource.APPEND),
            row(4, QueueItemSource.CONTEXT), row(5, QueueItemSource.CONTEXT), row(6, QueueItemSource.CONTEXT),
        )
        assertThat(SessionTimeline.navigationOrder(rows, 1, 5)).containsExactly(1L, 4L, 5L, 2L, 3L, 6L).inOrder()
        assertThat(SessionTimeline.navigationOrder(rows, 1, 3)).isNull() // explicit target
        assertThat(SessionTimeline.navigationOrder(rows, 5, 1)).isNull() // history row
        assertThat(SessionTimeline.navigationOrder(rows, 4, 6)).isNull() // nothing explicit skipped
        assertThat(SessionTimeline.navigationOrder(rows, null, 6)).isNull()
    }

    // --- R11-20 count-in only from the Practice transport (BN-211, G4 first-track lateness) ---

    private fun countInRig(bpm: Float, tagBpm: Float? = null): Triple<TestScope, SimulatedAudioEngine, PlaybackController> {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository().apply { state.value = PracticeState(songId = 0, bpm = bpm) }
        val settings = FakeSettingsRepository().apply { put(SettingsKeys.COUNT_IN_BARS, "1") }
        val controller = controller(queue, engine, scope, settings = settings, practice = practice)
        queue.seedSongs(sampleSong(id = 1, durationMs = 10_000).copy(tagBpm = tagBpm))
        controller.playSong(1)
        scope.runCurrent()
        return Triple(scope, engine, controller)
    }

    @Test
    fun `library play never counts in so the first track ends on time`() = runTest {
        // Before BN-211 every play from the start ran a one-bar count-in with the position frozen,
        // so the first track of a new context ended ~2 s late (G4 emulator finding).
        val (scope, engine, _) = countInRig(bpm = 120f)

        assertThat(engine.lastCountInBeats).isEqualTo(0)
        scope.advanceTimeBy(1_000)
        scope.runCurrent()
        assertThat(engine.state.value.positionMs).isAtLeast(900L)
    }

    @Test
    fun `practice transport play from the start counts in and a plain resume does not`() = runTest {
        val (scope, engine, controller) = countInRig(bpm = 120f)
        controller.pause()
        controller.seekTo(0)
        scope.runCurrent()

        controller.togglePlayPause(fromPracticeTransport = true)
        scope.runCurrent()
        assertThat(engine.lastCountInBeats).isEqualTo(4)

        controller.pause()
        controller.seekTo(0)
        scope.runCurrent()
        controller.play()
        scope.runCurrent()
        assertThat(engine.lastCountInBeats).isEqualTo(0)
    }

    @Test
    fun `practice transport play without a known BPM does not count in`() = runTest {
        val (scope, engine, controller) = countInRig(bpm = 0f)
        controller.pause()
        controller.seekTo(0)
        scope.runCurrent()

        controller.play(fromPracticeTransport = true)
        scope.runCurrent()
        assertThat(engine.lastCountInBeats).isEqualTo(0)
    }

    /** R11-28 / R8.7-06 (BN-261, BN-211 exit): the tag BPM feeds the count-in while practice BPM is unset. */
    @Test
    fun `practice transport count-in uses the song tag BPM when no BPM is stored`() = runTest {
        val (scope, engine, controller) = countInRig(bpm = 0f, tagBpm = 100f)
        assertThat(controller.effectivePractice.value?.bpm).isEqualTo(100f)
        controller.pause()
        controller.seekTo(0)
        scope.runCurrent()

        controller.play(fromPracticeTransport = true)
        scope.runCurrent()
        assertThat(engine.lastCountInBeats).isEqualTo(4)
        assertThat(engine.lastBpm).isEqualTo(100f)
    }

    @Test
    fun `a stored or tapped BPM wins over the tag BPM`() = runTest {
        val (scope, engine, controller) = countInRig(bpm = 90f, tagBpm = 140f)
        controller.pause()
        controller.seekTo(0)
        scope.runCurrent()

        controller.play(fromPracticeTransport = true)
        scope.runCurrent()
        assertThat(engine.lastBpm).isEqualTo(90f)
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
        // The previous current row stays as history (R9-05); the new context starts after it.
        assertThat(fromCurrent(controller)).containsExactly(1L, 2L)
    }

    /** Song ids from the current row to the end of the queue. */
    private fun fromCurrent(controller: PlaybackController): List<Long> {
        val s = controller.session.value
        val ci = s.queue.indexOfFirst { it.queueItem.id == s.playbackState.currentQueueItemId }
        return s.queue.drop(ci.coerceAtLeast(0)).map { it.song.id }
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

    /**
     * BN-300 producer side: every seekTo (paused or playing) bumps [PlaybackSession.seekCount],
     * and the session that carries a new count already carries the landed position, so the
     * session adapter publishes its SEEK discontinuity at the right place.
     */
    @Test
    fun `seekTo bumps seekCount together with the landed position`() = runTest {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)

        val song = sampleSong(id = 1, durationMs = 30_000)
        queue.seedSongs(song)
        controller.playSong(song.id)
        scope.runCurrent()
        controller.pause()
        scope.runCurrent()
        val before = controller.session.value.seekCount
        val seen = mutableListOf<PlaybackSession>()
        val job = scope.launch { controller.session.collect { seen += it } }
        scope.runCurrent()

        for ((i, target) in listOf(3_200L, 3_400L, 3_600L).withIndex()) {
            controller.seekTo(target)
            scope.runCurrent()
            assertThat(controller.session.value.seekCount).isEqualTo(before + i + 1)
            assertThat(controller.session.value.positionMs).isEqualTo(target)
        }
        // No emission ever pairs a new count with a stale position.
        seen.zipWithNext().filter { (a, b) -> a.seekCount != b.seekCount }.forEach { (_, b) ->
            assertThat(b.positionMs).isIn(listOf(3_200L, 3_400L, 3_600L))
        }
        job.cancel()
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

    // --- P4 queue / transition behaviour ---------------------------------------------------------

    private class Rig(
        val scope: TestScope,
        val queue: FakeQueueRepository,
        val engine: SimulatedAudioEngine,
        val library: FakeLibraryRepository,
        val settings: FakeSettingsRepository,
        val controller: PlaybackController,
    ) {
        fun run() = scope.runCurrent()
        fun advance(ms: Long) {
            scope.advanceTimeBy(ms)
            scope.runCurrent()
        }
        val currentSongId: Long? get() = controller.session.value.currentSong?.id
    }

    private fun rig(
        vararg songs: Song,
        settings: FakeSettingsRepository = FakeSettingsRepository(),
        folders: List<Folder> = emptyList(),
    ): Rig {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        queue.seedSongs(*songs)
        library.allSongs.value = songs.toList()
        library.folders.value = folders
        val controller = controller(queue, engine, scope, library = library, settings = settings)
        return Rig(scope, queue, engine, library, settings, controller).also { it.run() }
    }

    private fun track(id: Long, folderId: Long = 1, trackNo: Int? = id.toInt(), durationMs: Long = 10_000) =
        sampleSong(id, durationMs, uri = "content://t$id").copy(folderId = folderId, trackNo = trackNo)

    @Test
    fun `gapless is armed at prefetch and promotes without an ended state`() = runTest {
        val r = rig(track(1), track(2))
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(2)
        r.advance(400)

        assertThat(r.engine.state.value.hasNextPrepared).isTrue()
        assertThat(r.engine.state.value.nextUri).isEqualTo("content://t2")

        r.advance(10_000)
        assertThat(r.engine.promotions).isEqualTo(1)
        assertThat(r.engine.endedCount).isEqualTo(0)
        assertThat(r.engine.state.value.preparedUri).isEqualTo("content://t2")
        assertThat(r.currentSongId).isEqualTo(2L)
        assertThat(r.engine.state.value.isPlaying).isTrue()
    }

    @Test
    fun `gapless off with no crossfade never pre-opens`() = runTest {
        val settings = FakeSettingsRepository().apply { put("playback.gapless", "false") }
        val r = rig(track(1), track(2), settings = settings)
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(2)
        r.advance(9_000)
        assertThat(r.engine.state.value.hasNextPrepared).isFalse()
        r.advance(2_000)
        assertThat(r.currentSongId).isEqualTo(2L)
        assertThat(r.engine.promotions).isEqualTo(0)
    }

    @Test
    fun `manual skip near the end plays the prefetched target immediately`() = runTest {
        val r = rig(track(1, durationMs = 30_000), track(2), track(3))
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(2)
        r.queue.addToQueue(3)
        r.run()
        r.controller.seekTo(25_000)
        r.advance(400)
        assertThat(r.engine.state.value.nextUri).isEqualTo("content://t2")

        r.controller.skipToNext()
        r.run()
        assertThat(r.engine.state.value.preparedUri).isEqualTo("content://t2")
        assertThat(r.engine.state.value.positionMs).isLessThan(1_000L)
        assertThat(r.currentSongId).isEqualTo(2L)

        // The target is heard to its end and then 3 follows (it is not skipped).
        r.advance(10_400)
        assertThat(r.currentSongId).isEqualTo(3L)
    }

    @Test
    fun `queue edit right after current drops the armed lane`() = runTest {
        val settings = FakeSettingsRepository().apply { put(SettingsKeys.PLAY_NEXT_INSERTION, "immediate") }
        val r = rig(track(1), track(2), track(3), settings = settings)
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(2)
        r.advance(400)
        assertThat(r.engine.state.value.nextUri).isEqualTo("content://t2")

        r.controller.playNext(3)
        r.run()
        assertThat(r.controller.session.value.queue.map { it.song.id }).containsExactly(1L, 3L, 2L).inOrder()
        r.advance(400)
        assertThat(r.engine.state.value.nextUri).isEqualTo("content://t3")
        r.advance(10_000)
        assertThat(r.currentSongId).isEqualTo(3L)
    }

    @Test
    fun `repeat one never pre-opens the next song and restarts`() = runTest {
        val r = rig(track(1), track(2))
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(2)
        r.controller.setRepeatMode(RepeatMode.ONE)
        r.advance(9_800)
        assertThat(r.engine.state.value.hasNextPrepared).isFalse()
        r.advance(600)
        assertThat(r.currentSongId).isEqualTo(1L)
        assertThat(r.engine.state.value.isPlaying).isTrue()
    }

    @Test
    fun `tap after an album continues the tapped song's context not the old album`() = runTest {
        val album = listOf(track(1), track(2), track(3))
        val x = track(10, folderId = 5, trackNo = 1)
        val y = track(11, folderId = 5, trackNo = 2)
        val r = rig(*(album + x + y).toTypedArray())
        r.controller.playSongIds(listOf(1, 2, 3), contextType = PlaybackContext.FOLDER, contextId = "1")
        r.run()
        r.advance(10_400) // album track 1 plays through
        assertThat(r.currentSongId).isEqualTo(2L)

        r.controller.playSong(10, contextType = PlaybackContext.FOLDER, contextId = "5")
        r.run()
        assertThat(r.currentSongId).isEqualTo(10L)
        r.advance(10_400)
        assertThat(r.currentSongId).isEqualTo(11L)
        assertThat(r.controller.session.value.playbackState.contextId).isEqualTo("5")
    }

    @Test
    fun `new context keeps pending user items ahead of the context`() = runTest {
        val r = rig(track(1), track(2), track(3), track(4))
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(4)
        r.run()
        r.controller.playSongIds(listOf(2, 3))
        r.run()
        assertThat(fromCurrent(r.controller)).containsExactly(2L, 4L, 3L).inOrder()
        val sources = r.controller.session.value.queue.map { it.queueItem.source }
        assertThat(sources.last()).isEqualTo(QueueItemSource.CONTEXT)
    }

    @Test
    fun `auto-continue resumes after the last context item played`() = runTest {
        val r = rig(track(1), track(2), track(3), track(9, folderId = 7))
        r.controller.playSong(1, contextType = PlaybackContext.FOLDER, contextId = "1")
        r.run()
        r.controller.playNext(9) // out-of-context Play Next
        r.run()
        r.advance(10_400)
        assertThat(r.currentSongId).isEqualTo(9L)
        r.advance(10_400)
        assertThat(r.currentSongId).isEqualTo(2L)
        r.advance(10_400)
        assertThat(r.currentSongId).isEqualTo(3L)
    }

    @Test
    fun `auto-continue target is pre-opened and promoted gaplessly`() = runTest {
        val r = rig(track(1), track(2))
        r.controller.playSong(1, contextType = PlaybackContext.FOLDER, contextId = "1")
        r.advance(400)
        assertThat(r.engine.state.value.nextUri).isEqualTo("content://t2")
        r.advance(10_000)
        assertThat(r.engine.promotions).isEqualTo(1)
        assertThat(r.currentSongId).isEqualTo(2L)
        assertThat(r.controller.session.value.currentEntry?.queueItem?.source).isEqualTo(QueueItemSource.CONTEXT)
    }

    @Test
    fun `shuffle on reorders upcoming context rows and keeps user rows, off restores order`() = runTest {
        val songs = (1L..8L).map { track(it) }
        val r = rig(*(songs + track(20, folderId = 9)).toTypedArray())
        r.controller.playSongIds((1L..8L).toList(), contextType = PlaybackContext.FOLDER, contextId = "1")
        r.run()
        r.controller.playNext(20)
        r.run()
        val before = r.controller.session.value.queue.map { it.queueItem.id }

        r.controller.toggleShuffle()
        r.run()
        val shuffled = r.controller.session.value
        assertThat(shuffled.playbackState.shuffleMode).isEqualTo(ShuffleMode.SONGS)
        val ids = shuffled.queue.map { it.song.id }
        assertThat(ids.take(2)).containsExactly(1L, 20L).inOrder()
        assertThat(ids.drop(2)).containsExactlyElementsIn((2L..8L).toList())
        assertThat(shuffled.queue.map { it.queueItem.id }.toSet()).isEqualTo(before.toSet())

        r.controller.toggleShuffle()
        r.run()
        val restored = r.controller.session.value
        assertThat(restored.playbackState.shuffleMode).isEqualTo(ShuffleMode.OFF)
        assertThat(restored.queue.map { it.song.id }).containsExactly(1L, 20L, 2L, 3L, 4L, 5L, 6L, 7L, 8L).inOrder()
    }

    @Test
    fun `within-context mode reads as songs`() = runTest {
        val r = rig(track(1), track(2))
        r.controller.setShuffleMode(ShuffleMode.WITHIN_CONTEXT)
        r.run()
        assertThat(r.controller.session.value.playbackState.shuffleMode).isEqualTo(ShuffleMode.SONGS)
        assertThat(ShuffleOrder.parseMode("within_context")).isEqualTo(ShuffleMode.SONGS)
    }

    @Test
    fun `global shuffle stores a compact all-songs context and auto-continues without repeats`() = runTest {
        val songs = (1L..6L).map { track(it) }
        val r = rig(*songs.toTypedArray())
        r.controller.shuffleAll()
        r.run()
        val state = r.controller.session.value.playbackState
        assertThat(state.contextType).isEqualTo(PlaybackContext.ALL_SONGS)
        assertThat(state.contextId).isEmpty()
        assertThat(state.shuffleMode).isEqualTo(ShuffleMode.SONGS)
        assertThat(r.controller.session.value.queue).hasSize(1)

        val played = mutableListOf(r.currentSongId!!)
        repeat(5) {
            r.controller.skipToNext()
            r.run()
            played += r.currentSongId!!
        }
        assertThat(played.toSet()).hasSize(6)
    }

    @Test
    fun `global shuffle honours the eligible set and EXCL_SHUFFLE`() = runTest {
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "ok"),
            Folder(id = 2, rootId = 1, relPath = "skip", flags = FolderFlag.EXCL_SHUFFLE.bit),
        )
        val r = rig(track(1), track(2), track(3, folderId = 2), track(4), folders = folders)
        r.controller.shuffleAll(eligibleSongIds = listOf(1L, 2L, 3L))
        r.run()
        val played = mutableSetOf(r.currentSongId!!)
        repeat(4) {
            r.controller.skipToNext()
            r.run()
            played += r.currentSongId!!
        }
        assertThat(played).containsExactly(1L, 2L)
    }

    @Test
    fun `restored privacy-scoped global shuffle never resurfaces private songs`() = runTest {
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "open"),
            Folder(id = 2, rootId = 1, relPath = "secret", flags = FolderFlag.PRIVATE.bit),
        )
        val songs = listOf(track(1), track(2), track(3), track(7, folderId = 2), track(8, folderId = 2))
        val r = rig(*songs.toTypedArray(), folders = folders)
        val visible = PrivacyFilter.visibleSongs(songs, folders, revealed = false).map { it.id }
        r.controller.shuffleAll(eligibleSongIds = visible)
        r.run()

        // Process death: a fresh controller over the same persisted queue and settings.
        val scope2 = TestScope(StandardTestDispatcher())
        val restored = controller(
            r.queue,
            SimulatedAudioEngine(scope2),
            scope2,
            library = r.library,
            settings = r.settings,
        )
        scope2.runCurrent()
        assertThat(restored.session.value.playbackState.contextType).isEqualTo(PlaybackContext.ALL_SONGS)
        val played = mutableSetOf(restored.session.value.currentSong!!.id)
        repeat(6) {
            restored.skipToNext()
            scope2.runCurrent()
            restored.session.value.currentSong?.id?.let(played::add)
        }
        assertThat(played).containsNoneOf(7L, 8L)
        assertThat(played).containsExactly(1L, 2L, 3L)
    }

    @Test
    fun `list contexts persist a bounded context id`() = runTest {
        val ids = (1L..500L).toList()
        val r = rig(*ids.map { track(it) }.toTypedArray())
        r.controller.playSongIds(ids)
        r.run()
        val contextId = r.controller.session.value.playbackState.contextId.orEmpty()
        assertThat(contextId.length).isAtMost(PlaybackContext.MAX_CONTEXT_ID_LENGTH)
        assertThat(PlaybackContext.isCompactListId(contextId)).isTrue()
    }

    @Test
    fun `repeat setting drives the playback state and cycleRepeat writes it`() = runTest {
        val r = rig(track(1))
        r.settings.put(SettingsKeys.REPEAT, "one")
        r.run()
        assertThat(r.controller.session.value.playbackState.repeatMode).isEqualTo(RepeatMode.ONE)

        r.controller.cycleRepeat()
        r.run()
        assertThat(r.controller.session.value.playbackState.repeatMode).isEqualTo(RepeatMode.OFF)
        assertThat(r.settings.observeValue(SettingsKeys.REPEAT).first()).isEqualTo("off")
    }

    @Test
    fun `tap action options`() = runTest {
        val r = rig(track(1), track(2), track(3))
        r.settings.put(SettingsKeys.TAP_ACTION, "enqueue")
        var outcome: TapOutcome? = null
        r.scope.launch { outcome = r.controller.onSongTapped(1, PlaybackContext.FOLDER, "1") }
        r.run()
        assertThat(outcome).isEqualTo(TapOutcome.PLAYED_FROM_ENQUEUE)
        assertThat(r.currentSongId).isEqualTo(1L)

        r.scope.launch { outcome = r.controller.onSongTapped(2, PlaybackContext.FOLDER, "1") }
        r.run()
        assertThat(outcome).isEqualTo(TapOutcome.ENQUEUED)
        assertThat(r.controller.session.value.queue.last().queueItem.source).isEqualTo(QueueItemSource.APPEND)

        r.settings.put(SettingsKeys.TAP_ACTION, "play_only")
        r.scope.launch { outcome = r.controller.onSongTapped(3, PlaybackContext.FOLDER, "1") }
        r.run()
        assertThat(outcome).isEqualTo(TapOutcome.PLAYED_ONLY)
        assertThat(r.currentSongId).isEqualTo(3L)
        assertThat(r.controller.session.value.playbackState.contextType).isNull()

        r.settings.put(SettingsKeys.TAP_ACTION, "ask")
        r.scope.launch { outcome = r.controller.onSongTapped(1, PlaybackContext.FOLDER, "1") }
        r.run()
        assertThat(outcome).isEqualTo(TapOutcome.ASK)
        assertThat(r.currentSongId).isEqualTo(3L)

        r.settings.put(SettingsKeys.TAP_ACTION, "play_in_context")
        r.scope.launch { outcome = r.controller.onSongTapped(1, PlaybackContext.FOLDER, "1") }
        r.run()
        assertThat(outcome).isEqualTo(TapOutcome.PLAYED_IN_CONTEXT)
        assertThat(r.controller.session.value.playbackState.contextType).isEqualTo(PlaybackContext.FOLDER)
    }

    @Test
    fun `play only stops after the explicit queue drains`() = runTest {
        val r = rig(track(1), track(2))
        r.controller.playOnly(1)
        r.run()
        r.advance(10_400)
        assertThat(r.currentSongId).isEqualTo(1L)
        assertThat(r.controller.session.value.playWhenReady).isFalse()
    }

    @Test
    fun `stop after current pauses at the item end parked on the next item`() = runTest {
        val r = rig(track(1), track(2))
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(2)
        r.run()
        r.controller.stopAfterCurrent()
        r.advance(9_600)
        assertThat(r.engine.state.value.hasNextPrepared).isFalse()
        r.advance(800)
        assertThat(r.controller.session.value.playWhenReady).isFalse()
        assertThat(r.engine.state.value.isPlaying).isFalse()
        assertThat(r.currentSongId).isEqualTo(2L)
        assertThat(r.engine.state.value.positionMs).isEqualTo(0L)
        assertThat(r.controller.stopAfterCurrent.value).isFalse()
    }

    @Test
    fun `focus denial keeps transport paused`() = runTest {
        val r = rig(track(1))
        r.controller.attachFocusGate { false }
        r.controller.playSong(1)
        r.run()
        assertThat(r.controller.session.value.playWhenReady).isFalse()
        assertThat(r.engine.state.value.isPlaying).isFalse()
    }

    @Test
    fun `manual crossfade opens the target on demand`() = runTest {
        val settings = FakeSettingsRepository().apply {
            put("playback.crossfadeManualSec", "3")
            put("playback.skipCrossfadeGapless", "false")
        }
        val r = rig(track(1, durationMs = 60_000), track(2), settings = settings)
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(2)
        r.advance(1_000)
        assertThat(r.engine.state.value.hasNextPrepared).isFalse()
        r.controller.skipToNext()
        r.run()
        assertThat(r.engine.promotions).isEqualTo(1)
        assertThat(r.currentSongId).isEqualTo(2L)
        assertThat(r.engine.state.value.preparedUri).isEqualTo("content://t2")
    }

    @Test
    fun `natural end crossfade while shuffled uses the shuffle-advance duration`() = runTest {
        val settings = FakeSettingsRepository().apply {
            put("playback.crossfadeShuffleSec", "4")
            put("playback.crossfadeNaturalSec", "0")
            put("playback.skipCrossfadeGapless", "false")
        }
        val r = rig(track(1, durationMs = 20_000), track(2), settings = settings)
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(2)
        r.queue.setShuffleMode(ShuffleMode.SONGS)
        r.run()
        r.advance(15_000)
        assertThat(r.currentSongId).isEqualTo(1L)
        r.advance(1_400) // inside the 4 s window → crossfade starts (sim promotes at once)
        assertThat(r.currentSongId).isEqualTo(2L)
        assertThat(r.engine.promotions).isEqualTo(1)
    }

    @Test
    fun `resume off starts the restored item from zero`() = runTest {
        val settings = FakeSettingsRepository().apply { put(SettingsKeys.RESUME_ON_LAUNCH, "false") }
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val song = track(1, durationMs = 60_000)
        queue.seedSongs(song)
        queue.addToQueue(1)
        val itemId = queue.observeQueue().first().first().id
        queue.setCurrentItem(itemId, 42_000L)
        val controller = controller(queue, engine, scope, settings = settings)
        scope.runCurrent()
        assertThat(engine.state.value.preparedUri).isNull()

        controller.play()
        scope.runCurrent()
        assertThat(engine.state.value.preparedUri).isEqualTo("content://t1")
        assertThat(engine.state.value.positionMs).isLessThan(1_000L)
    }

    @Test
    fun `resume on keeps the restored position`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val song = track(1, durationMs = 60_000)
        queue.seedSongs(song)
        queue.addToQueue(1)
        val itemId = queue.observeQueue().first().first().id
        queue.setCurrentItem(itemId, 42_000L)
        controller(queue, engine, scope)
        scope.runCurrent()
        assertThat(engine.state.value.positionMs).isEqualTo(42_000L)
    }

    /**
     * §9.2 [R9.2-05] / BN-301: a resumption PLAY (SystemUI card, Bluetooth PLAY on a cold start)
     * reaches `play()` before the launch restore has run, with no current row yet. The restore
     * alone (no UI) must then prepare the persisted row and start it. With Resume on launch off
     * the restore holds the row unprepared, so the play itself must find it (BN-303).
     */
    @Test
    fun `a play before the launch restore starts the persisted row`() = runTest {
        for (resume in listOf(true, false)) {
            val settings = FakeSettingsRepository().apply { put(SettingsKeys.RESUME_ON_LAUNCH, resume.toString()) }
            val scope = TestScope(StandardTestDispatcher())
            val queue = FakeQueueRepository()
            val engine = SimulatedAudioEngine(scope)
            val song = track(1, durationMs = 60_000)
            queue.seedSongs(song)
            queue.addToQueue(1)
            val itemId = queue.observeQueue().first().first().id
            queue.setCurrentItem(itemId, 42_000L)
            val controller = controller(queue, engine, scope, settings = settings)
            assertThat(controller.session.value.currentEntry).isNull()

            controller.play()
            scope.runCurrent()
            assertWithMessage("resume=$resume").that(engine.state.value.preparedUri).isEqualTo("content://t1")
            assertWithMessage("resume=$resume").that(engine.state.value.isPlaying).isTrue()
            if (resume) {
                assertThat(engine.state.value.positionMs).isEqualTo(42_000L)
            } else {
                assertThat(engine.state.value.positionMs).isLessThan(1_000L)
            }
            controller.stop()
            scope.runCurrent()
        }
    }

    @Test
    fun `long-track position is checkpointed while playing`() = runTest {
        val practice = FakePracticeRepository()
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val song = track(1, durationMs = 20 * 60_000L)
        queue.seedSongs(song)
        val controller = controller(queue, engine, scope, practice = practice)
        controller.playSong(1, contextType = null)
        scope.runCurrent()
        scope.advanceTimeBy(25_000)
        scope.runCurrent()
        assertThat(practice.observeState(1).first().lastPositionMs).isAtLeast(10_000L)
    }

    @Test
    fun `long-track memory is not applied on automatic advance`() = runTest {
        val practice = FakePracticeRepository()
        practice.setLastPosition(2, 90_000L)
        val settings = FakeSettingsRepository().apply { put("playback.gapless", "false") }
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val a = track(1)
        val b = track(2, durationMs = 15 * 60_000L)
        queue.seedSongs(a, b)
        val controller = controller(queue, engine, scope, settings = settings, practice = practice)
        controller.playSong(1, contextType = null)
        scope.runCurrent()
        queue.addToQueue(2)
        scope.advanceTimeBy(10_400)
        scope.runCurrent()
        assertThat(controller.session.value.currentSong?.id).isEqualTo(2L)
        assertThat(engine.state.value.positionMs).isLessThan(2_000L)
    }
    @Test
    fun `sleep timer with finish-track fades over the item end then pauses`() = runTest {
        val r = rig(track(1, durationMs = 120_000), track(2))
        val gain = OutputGainMixer(r.engine)
        val timer = SleepTimerController(r.controller, gain, r.settings, r.scope)
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(2)
        r.run()
        timer.start(SleepTimer.Config(durationMin = 1, fadeSec = 10, finishCurrent = true))
        r.advance(61_000)
        assertThat(r.controller.stopAfterCurrent.value).isTrue()
        assertThat(r.engine.state.value.isPlaying).isTrue()
        r.advance(9_000) // 70 s: far from the end, no fade yet, nothing pre-opened
        assertThat(gain.totalDb).isEqualTo(0f)
        assertThat(r.engine.state.value.hasNextPrepared).isFalse()
        r.advance(45_000) // 115 s: inside the last 10 s
        assertThat(gain.totalDb).isLessThan(0f)
        r.advance(6_000) // past the end
        assertThat(r.engine.state.value.isPlaying).isFalse()
        assertThat(r.controller.session.value.playWhenReady).isFalse()
        assertThat(r.currentSongId).isEqualTo(2L)
        assertThat(timer.running.value).isFalse()
        assertThat(gain.totalDb).isEqualTo(0f)
    }

    @Test
    fun `sleep timer cancel clears finish-track and the fade term`() = runTest {
        val r = rig(track(1, durationMs = 600_000))
        val gain = OutputGainMixer(r.engine)
        val timer = SleepTimerController(r.controller, gain, r.settings, r.scope)
        r.controller.playSong(1, contextType = null)
        r.run()
        timer.start(SleepTimer.Config(durationMin = 1, fadeSec = 10, finishCurrent = true))
        r.advance(61_000)
        assertThat(r.controller.stopAfterCurrent.value).isTrue()
        timer.cancel()
        r.run()
        assertThat(r.controller.stopAfterCurrent.value).isFalse()
        assertThat(gain.totalDb).isEqualTo(0f)
    }

    @Test
    fun `user pause during the finish-track wait disarms stop-after-current`() = runTest {
        val r = rig(track(1, durationMs = 600_000), track(2))
        val gain = OutputGainMixer(r.engine)
        val timer = SleepTimerController(r.controller, gain, r.settings, r.scope)
        r.controller.playSong(1, contextType = null)
        r.run()
        r.queue.addToQueue(2)
        r.run()
        timer.start(SleepTimer.Config(durationMin = 1, fadeSec = 10, finishCurrent = true))
        r.advance(61_000)
        assertThat(r.controller.stopAfterCurrent.value).isTrue()

        r.controller.pause()
        r.advance(400)
        assertThat(timer.running.value).isFalse()
        assertThat(r.controller.stopAfterCurrent.value).isFalse()
    }

    @Test
    fun `repeat queue loops the current context, not history from an earlier context`() = runTest {
        val r = rig(track(1), track(2), track(10, folderId = 5))
        r.controller.playSongIds(listOf(1, 2))
        r.run()
        r.controller.playSong(10, contextType = null)
        r.run()
        assertThat(r.controller.session.value.queue.map { it.song.id }).containsExactly(1L, 10L).inOrder()
        r.controller.setRepeatMode(RepeatMode.QUEUE)
        r.run()

        r.advance(10_400) // 10 ends; the loop is [10], so it restarts instead of replaying song 1
        assertThat(r.currentSongId).isEqualTo(10L)
        assertThat(r.engine.state.value.isPlaying).isTrue()
    }

    private fun Rig.withUnmountedRoot7() {
        library.roots.value = listOf(
            dev.trackforge.player.core.model.Root(
                id = 7,
                type = dev.trackforge.player.core.model.RootType.MAIN,
                treeUri = "sd",
                availability = dev.trackforge.player.core.model.RootAvailability.UNMOUNTED,
            ),
            dev.trackforge.player.core.model.Root(id = 8, type = dev.trackforge.player.core.model.RootType.MAIN, treeUri = "int"),
        )
        run()
    }

    @Test
    fun `tapping an unavailable song in all songs skips to the next playable context song with a toast`() = runTest {
        val r = rig(track(1).copy(rootId = 8), track(2).copy(rootId = 7), track(3).copy(rootId = 8))
        r.withUnmountedRoot7()
        val notices = mutableListOf<String>()
        val collector = r.scope.launch { r.controller.notices.collect { notices += it } }

        r.controller.playSong(2, contextType = PlaybackContext.ALL_SONGS)
        r.run()

        assertThat(r.currentSongId).isEqualTo(3L)
        assertThat(r.engine.state.value.preparedUri).isEqualTo("content://t3")
        assertThat(notices).containsExactly("Skipped \"Song 2\": its storage is not available.")
        collector.cancel()
    }

    @Test
    fun `auto-continue passes over songs of an unavailable root`() = runTest {
        val r = rig(track(1).copy(rootId = 8), track(2).copy(rootId = 7), track(3).copy(rootId = 8))
        r.withUnmountedRoot7()

        r.controller.playSong(1, contextType = PlaybackContext.ALL_SONGS)
        r.run()
        r.advance(10_400)

        assertThat(r.currentSongId).isEqualTo(3L)
        assertThat(r.engine.state.value.isPlaying).isTrue()
    }

    @Test
    fun `auto-continue after an excluded song tapped in all songs carries on after it`() = runTest {
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "ok"),
            Folder(id = 2, rootId = 1, relPath = "skip", flags = FolderFlag.EXCL_SHUFFLE.bit),
        )
        val r = rig(track(1), track(2), track(3, folderId = 2), track(4), folders = folders)
        r.controller.playSong(3, contextType = PlaybackContext.ALL_SONGS)
        r.run()
        r.advance(10_400)
        assertThat(r.currentSongId).isEqualTo(4L)
    }

    @Test
    fun `reshuffle on wrap keeps every context song in each repeat cycle`() = runTest {
        val r = rig(track(1), track(2), track(3), track(4))
        r.controller.playSongIds(listOf(1, 2, 3, 4), contextType = PlaybackContext.FOLDER, contextId = "1")
        r.run()
        r.controller.setShuffleMode(ShuffleMode.SONGS)
        r.controller.setRepeatMode(RepeatMode.QUEUE)
        r.run()
        // Several wraps: the reshuffle moves the context start row, and the loop must still cover
        // all four rows (no song falls out and gets re-supplied by auto-continue as a new row).
        repeat(8) {
            val played = mutableSetOf(r.currentSongId!!)
            repeat(3) {
                r.controller.skipToNext()
                r.run()
                played += r.currentSongId!!
            }
            assertThat(played).containsExactly(1L, 2L, 3L, 4L)
            assertThat(r.controller.session.value.queue).hasSize(4)
            r.controller.skipToNext() // wrap (reshuffles)
            r.run()
        }
    }

    /** Records the window ends the controller hands the engine (BN-107). */
    private class WindowEndRecorder(private val sim: SimulatedAudioEngine) : AudioEngine by sim {
        val windowEnds = mutableListOf<Long>()
        val nextWindowEnds = mutableListOf<Long>()
        override fun setWindowEnd(endMs: Long) { windowEnds += endMs }
        override fun setNextWindowEnd(endMs: Long) { nextWindowEnds += endMs }
    }

    @Test
    fun `cue children hand their window end to the engine for the current and the prefetched lane`() = runTest {
        // D1 emulator run: without the end, the gapless join waited for the image file's EOF,
        // so cue track 2 played on through track 3's audio and track 3 then repeated.
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = WindowEndRecorder(SimulatedAudioEngine(scope))
        val cue2 = sampleSong(2, 10_000, uri = "content://image.flac#cue=2").copy(cueStartMs = 10_000, cueEndMs = 20_000)
        val cue3 = sampleSong(3, 10_000, uri = "content://image.flac#cue=3").copy(cueStartMs = 20_000, cueEndMs = 30_000)
        val plain = sampleSong(4, 10_000, uri = "content://plain.flac")
        queue.seedSongs(cue2, cue3, plain)
        val controller = controller(queue, engine, scope)

        controller.playSong(2, contextType = null)
        scope.runCurrent()
        assertThat(engine.windowEnds.last()).isEqualTo(20_000L)

        queue.addToQueue(3)
        scope.advanceTimeBy(400)
        scope.runCurrent()
        assertThat(engine.nextWindowEnds).isNotEmpty()
        assertThat(engine.nextWindowEnds.last()).isEqualTo(30_000L)

        // A full-file track plays to EOF: its window end is cleared, never the tag duration.
        controller.playSong(4, contextType = null)
        scope.runCurrent()
        assertThat(engine.windowEnds.last()).isEqualTo(0L)
    }

    /** Engine whose next-lane open always fails silently (like NativeAudioEngine's caught errors). */
    private class NoNextLaneEngine(private val sim: SimulatedAudioEngine) : AudioEngine by sim {
        var prepareNextCalls = 0
        override suspend fun prepareNext(uri: String, durationMs: Long, startPositionMs: Long) {
            prepareNextCalls += 1
        }
    }

    @Test
    fun `a failed next-lane open is not retried every tick`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val sim = SimulatedAudioEngine(scope)
        val engine = NoNextLaneEngine(sim)
        queue.seedSongs(track(1), track(2))
        val controller = controller(queue, engine, scope)
        controller.playSong(1, contextType = null)
        scope.runCurrent()
        queue.addToQueue(2)
        scope.runCurrent()
        scope.advanceTimeBy(5_000)
        scope.runCurrent()
        assertThat(engine.prepareNextCalls).isEqualTo(1)
        // EOS still advances with a hard prepare.
        scope.advanceTimeBy(5_400)
        scope.runCurrent()
        assertThat(controller.session.value.currentSong?.id).isEqualTo(2L)
    }

    @Test
    fun `next song DSP goes to its own front end and the current graph is kept`() = runTest {
        // §8.1 dual front end: B's per-track DSP (practice trim/tempo) is pushed with
        // configureNextDsp at prefetch and crossfade start; A's graph is not overwritten
        // at beginTransition; B's full config is applied once the transition is adopted.
        val settings = FakeSettingsRepository().apply {
            put("playback.crossfadeNaturalSec", "3")
            put("playback.skipCrossfadeGapless", "false")
        }
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val practice = FakePracticeRepository()
        practice.state.value = PracticeState(songId = 2, speedPct = 80, trimDb = -4f)
        queue.seedSongs(track(1), track(2))
        val controller = controller(queue, engine, scope, settings = settings, practice = practice)
        controller.playSong(1, contextType = null)
        scope.runCurrent()
        assertThat(engine.lastDsp?.trimDb).isWithin(0.01f).of(0f)
        queue.addToQueue(2)
        scope.runCurrent()
        scope.advanceTimeBy(7_400)
        scope.runCurrent()

        assertThat(controller.session.value.currentSong?.id).isEqualTo(2L)
        assertThat(engine.lastNextDsp?.trimDb).isWithin(0.01f).of(-4f)
        assertThat(engine.lastNextDsp?.tempoRatio).isWithin(0.01f).of(0.80f)
        // At crossfade start the current graph still carried A's parameters.
        assertThat(engine.dspAtLastCrossfade?.trimDb).isWithin(0.01f).of(0f)
        assertThat(engine.dspAtLastCrossfade?.tempoRatio).isWithin(0.01f).of(1f)
        // After adoption the current graph is B's.
        assertThat(engine.lastDsp?.trimDb).isWithin(0.01f).of(-4f)
        assertThat(engine.lastDsp?.tempoRatio).isWithin(0.01f).of(0.80f)
    }

    @Test
    fun `natural-end crossfade closes the outgoing listen exactly once`() = runTest {
        val settings = FakeSettingsRepository().apply {
            put("playback.crossfadeNaturalSec", "3")
            put("playback.skipCrossfadeGapless", "false")
        }
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val listens = mockk<ListenRecorder>(relaxed = true)
        queue.seedSongs(track(1), track(2))
        val controller = controller(queue, engine, scope, settings = settings, listenRecorder = listens)
        controller.playSong(1, contextType = null)
        scope.runCurrent()
        queue.addToQueue(2)
        scope.runCurrent()
        clearMocks(listens, answers = false)
        scope.advanceTimeBy(7_400)
        scope.runCurrent()
        assertThat(controller.session.value.currentSong?.id).isEqualTo(2L)
        verify(exactly = 1) {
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
    fun `a song of an unavailable root is skipped at prepare with a toast`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        library.roots.value = listOf(
            dev.trackforge.player.core.model.Root(
                id = 7,
                type = dev.trackforge.player.core.model.RootType.MAIN,
                treeUri = "sd",
                availability = dev.trackforge.player.core.model.RootAvailability.UNMOUNTED,
            ),
            dev.trackforge.player.core.model.Root(id = 8, type = dev.trackforge.player.core.model.RootType.MAIN, treeUri = "int"),
        )
        val controller = controller(queue, engine, scope, library)
        val notices = mutableListOf<String>()
        val collector = scope.launch { controller.notices.collect { notices += it } }
        queue.seedSongs(
            sampleSong(1, 30_000, uri = "content://sd/1").copy(rootId = 7),
            sampleSong(2, 30_000, uri = "content://int/2").copy(rootId = 8),
        )
        scope.runCurrent()

        controller.playSongIds(listOf(1L, 2L))
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(2L)
        assertThat(engine.state.value.preparedUri).isEqualTo("content://int/2")
        assertThat(notices).containsExactly("Skipped \"Song 1\": its storage is not available.")
        collector.cancel()
    }

    @Test
    fun `a missing song mid-queue is skipped at prepare with a toast`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)
        val notices = mutableListOf<String>()
        val collector = scope.launch { controller.notices.collect { notices += it } }
        queue.seedSongs(
            sampleSong(1, 30_000).copy(missing = true),
            sampleSong(2, 30_000).copy(excluded = true),
            sampleSong(3, 30_000),
        )

        controller.playSongIds(listOf(1L, 2L, 3L))
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(3L)
        assertThat(engine.state.value.preparedUri).isEqualTo("content://song/3")
        assertThat(notices.first()).isEqualTo("Skipped \"Song 1\": the file is missing.")
        collector.cancel()
    }

    @Test
    fun `nothing playable after an unavailable song stops with an error and a toast`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        library.roots.value = listOf(
            dev.trackforge.player.core.model.Root(
                id = 7,
                type = dev.trackforge.player.core.model.RootType.MAIN,
                treeUri = "sd",
                availability = dev.trackforge.player.core.model.RootAvailability.PERMISSION_LOST,
            ),
        )
        val controller = controller(queue, engine, scope, library)
        val notices = mutableListOf<String>()
        val collector = scope.launch { controller.notices.collect { notices += it } }
        queue.seedSongs(sampleSong(1, 30_000).copy(rootId = 7))
        scope.runCurrent()

        controller.playSongIds(listOf(1L))
        scope.runCurrent()

        assertThat(engine.state.value.preparedUri).isNull()
        assertThat(engine.state.value.isPlaying).isFalse()
        assertThat(notices).containsExactly("Can't play \"Song 1\": its storage is not available.")
        collector.cancel()
    }

    @Test
    fun `a rule-excluded song is skipped with its own toast`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)
        val notices = mutableListOf<String>()
        val collector = scope.launch { controller.notices.collect { notices += it } }
        queue.seedSongs(sampleSong(1, 30_000).copy(excluded = true), sampleSong(2, 30_000))

        controller.playSongIds(listOf(1L, 2L))
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(2L)
        assertThat(notices).containsExactly("Skipped \"Song 1\": a scanner rule excludes it.")
        collector.cancel()
    }

    @Test
    fun `a queued song of a removed root is skipped with a toast instead of an engine prepare`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        library.roots.value = listOf(
            dev.trackforge.player.core.model.Root(
                id = 7,
                type = dev.trackforge.player.core.model.RootType.MAIN,
                treeUri = "gone",
                enabled = false,
                removed = true,
            ),
            dev.trackforge.player.core.model.Root(id = 8, type = dev.trackforge.player.core.model.RootType.MAIN, treeUri = "int"),
        )
        val controller = controller(queue, engine, scope, library)
        val notices = mutableListOf<String>()
        val collector = scope.launch { controller.notices.collect { notices += it } }
        queue.seedSongs(
            sampleSong(1, 30_000, uri = "content://gone/1").copy(rootId = 7),
            sampleSong(2, 30_000, uri = "content://int/2").copy(rootId = 8),
        )
        scope.runCurrent()

        controller.playSongIds(listOf(1L, 2L))
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(2L)
        assertThat(engine.state.value.preparedUri).isEqualTo("content://int/2")
        assertThat(notices).containsExactly("Skipped \"Song 1\": its music folder was removed.")
        collector.cancel()
    }

    @Test
    fun `without repeat the skip stops at the queue end instead of replaying earlier rows`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)
        val notices = mutableListOf<String>()
        val collector = scope.launch { controller.notices.collect { notices += it } }
        queue.seedSongs(sampleSong(1, 30_000), sampleSong(2, 30_000), sampleSong(3, 30_000).copy(missing = true))

        controller.playSongIds(listOf(1L, 2L, 3L))
        scope.runCurrent()
        controller.playQueueItem(controller.session.value.queue[2].queueItem.id)
        scope.runCurrent()

        // Song 3 is the last row: rows 1 and 2 are history, not wrap targets.
        assertThat(notices).containsExactly("Can't play \"Song 3\": the file is missing.")
        assertThat(engine.state.value.isPlaying).isFalse()
        collector.cancel()
    }

    private fun rgSong(id: Long, album: String) =
        sampleSong(id, 30_000).copy(album = album, rgTrackGain = -3f, rgAlbumGain = -6f)

    @Test
    fun `smart replaygain uses album gain when the adjacent queue row shares the album`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)
        queue.seedSongs(rgSong(1, "Album"), rgSong(2, "Album"))

        controller.playSongIds(listOf(1L, 2L))
        scope.runCurrent()

        assertThat(engine.lastDsp?.rgGainDb).isEqualTo(-6f)
    }

    @Test
    fun `smart replaygain uses track gain when neighbours are from other albums`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val controller = controller(queue, engine, scope)
        queue.seedSongs(rgSong(1, "Album"), rgSong(3, "Other"))

        controller.playSongIds(listOf(1L, 3L))
        scope.runCurrent()
        assertThat(engine.lastDsp?.rgGainDb).isEqualTo(-3f)

        // An album playback context is an album context whatever the neighbours.
        controller.playSongIds(listOf(3L), contextType = PlaybackContext.ALBUM, contextId = "x")
        scope.runCurrent()
        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(3L)
        assertThat(engine.lastDsp?.rgGainDb).isEqualTo(-6f)
    }

    private fun unmountedRoot7(availability: dev.trackforge.player.core.model.RootAvailability =
        dev.trackforge.player.core.model.RootAvailability.UNMOUNTED) = listOf(
        dev.trackforge.player.core.model.Root(
            id = 7,
            type = dev.trackforge.player.core.model.RootType.MAIN,
            treeUri = "sd",
            availability = availability,
        ),
        dev.trackforge.player.core.model.Root(id = 8, type = dev.trackforge.player.core.model.RootType.MAIN, treeUri = "int"),
    )

    @Test
    fun `a card that is readable again is recovered at prepare instead of skipped`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        library.roots.value = unmountedRoot7()
        val probed = mutableListOf<Set<Long>?>()
        val recovery = object : RootRecovery {
            override suspend fun recover(rootIds: Set<Long>?): Set<Long> {
                probed += rootIds
                library.roots.value = unmountedRoot7(dev.trackforge.player.core.model.RootAvailability.OK)
                return setOf(7L)
            }
        }
        val controller = controller(queue, engine, scope, library, rootRecovery = recovery)
        val notices = mutableListOf<String>()
        val collector = scope.launch { controller.notices.collect { notices += it } }
        queue.seedSongs(
            sampleSong(1, 30_000, uri = "content://sd/1").copy(rootId = 7),
            sampleSong(2, 30_000, uri = "content://int/2").copy(rootId = 8),
        )
        scope.runCurrent()

        controller.playSongIds(listOf(1L, 2L))
        scope.runCurrent()

        assertThat(probed).containsExactly(setOf(7L))
        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(1L)
        assertThat(engine.state.value.preparedUri).isEqualTo("content://sd/1")
        assertThat(notices).isEmpty()
        collector.cancel()
    }

    /** A persisted session whose current row (song 1, root 7) was saved at 42 s. */
    private suspend fun FakeQueueRepository.restoredSession() {
        seedSongs(
            sampleSong(1, 60_000, uri = "content://sd/1").copy(rootId = 7),
            sampleSong(2, 60_000, uri = "content://int/2").copy(rootId = 8),
        )
        val current = startContext(listOf(1L, 2L))!!
        setPosition(current, 42_000L)
    }

    @Test
    fun `cold start keeps a restored row on an unmounted card in place and shows it unavailable`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        queue.restoredSession()
        val restoredId = queue.observePlaybackState().first().currentQueueItemId
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        library.roots.value = unmountedRoot7()
        val controller = controller(queue, engine, scope, library)
        val notices = mutableListOf<String>()
        val collector = scope.launch { controller.notices.collect { notices += it } }

        scope.runCurrent()

        val session = controller.session.value
        assertThat(session.playbackState.currentQueueItemId).isEqualTo(restoredId)
        assertThat(session.playbackState.positionMs).isEqualTo(42_000L)
        assertThat(session.currentUnavailable).isEqualTo(dev.trackforge.player.core.data.SongAvailability.Reason.ROOT_UNAVAILABLE)
        assertThat(engine.state.value.preparedUri).isNull()
        assertThat(engine.state.value.error).isNull()
        assertThat(notices).isEmpty()

        // The card comes back: the held row is prepared, still paused, at its saved position.
        library.roots.value = unmountedRoot7(dev.trackforge.player.core.model.RootAvailability.OK)
        scope.runCurrent()
        assertThat(engine.state.value.preparedUri).isEqualTo("content://sd/1")
        assertThat(engine.state.value.positionMs).isEqualTo(42_000L)
        assertThat(engine.state.value.isPlaying).isFalse()
        assertThat(controller.session.value.currentUnavailable).isNull()
        collector.cancel()
    }

    @Test
    fun `pausing or stopping a held restored row keeps its saved position`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        queue.restoredSession()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        library.roots.value = unmountedRoot7()
        val controller = controller(queue, engine, scope, library)
        scope.runCurrent()
        assertThat(controller.session.value.currentUnavailable).isNotNull()

        // e.g. becoming-noisy or a media-session pause while nothing is prepared.
        controller.pause()
        scope.runCurrent()
        assertThat(queue.observePlaybackState().first().positionMs).isEqualTo(42_000L)
        controller.stop()
        scope.runCurrent()
        assertThat(queue.observePlaybackState().first().positionMs).isEqualTo(42_000L)
        assertThat(controller.session.value.currentUnavailable).isNotNull()

        library.roots.value = unmountedRoot7(dev.trackforge.player.core.model.RootAvailability.OK)
        scope.runCurrent()
        assertThat(engine.state.value.preparedUri).isEqualTo("content://sd/1")
        assertThat(engine.state.value.positionMs).isEqualTo(42_000L)
    }

    @Test
    fun `pressing play on a held restored row skips it with a toast`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val queue = FakeQueueRepository()
        queue.restoredSession()
        val engine = SimulatedAudioEngine(scope)
        val library = FakeLibraryRepository()
        library.roots.value = unmountedRoot7()
        val controller = controller(queue, engine, scope, library)
        val notices = mutableListOf<String>()
        val collector = scope.launch { controller.notices.collect { notices += it } }
        scope.runCurrent()
        assertThat(controller.session.value.currentUnavailable).isNotNull()

        controller.play()
        scope.runCurrent()

        assertThat(controller.session.value.currentEntry?.song?.id).isEqualTo(2L)
        assertThat(engine.state.value.preparedUri).isEqualTo("content://int/2")
        assertThat(controller.session.value.currentUnavailable).isNull()
        assertThat(notices).containsExactly("Skipped \"Song 1\": its storage is not available.")
        collector.cancel()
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
    internal class FakeQueueRepository : QueueRepository {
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

        override suspend fun playNext(songId: Long, immediate: Boolean) {
            val current = items.value
            val index = QueueOps.playNextIndex(current, playback.value.currentQueueItemId, immediate)
            persist(current.toMutableList().apply { add(index, newItem(songId, QueueItemSource.PLAY_NEXT)) })
        }

        override suspend fun addToQueue(songId: Long) {
            val current = items.value
            val index = QueueOps.appendIndex(current, playback.value.currentQueueItemId)
            persist(current.toMutableList().apply { add(index, newItem(songId, QueueItemSource.APPEND)) })
        }

        override suspend fun playNow(songId: Long) {
            startContext(listOf(songId))
        }

        override suspend fun startContext(songIds: List<Long>): Long? {
            val first = songIds.firstOrNull() ?: return null
            val (next, start) = QueueOps.withNewContext(
                items.value,
                playback.value.currentQueueItemId,
                first,
                songIds.drop(1),
            ) { newItem(it, QueueItemSource.CONTEXT) }
            persist(next)
            val id = items.value[start].id
            setCurrentItem(id, positionMs = 0)
            return id
        }

        override suspend fun appendContext(songId: Long): Long {
            val item = newItem(songId, QueueItemSource.CONTEXT)
            persist(items.value + item)
            return item.id
        }

        override suspend fun reorderUpcoming(orderedItemIds: List<Long>) {
            val current = items.value
            val cid = playback.value.currentQueueItemId
            val ci = QueueOps.currentIndex(current, cid)
            persist(QueueOps.withUpcoming(current, cid, QueueOps.reordered(current.drop(ci + 1), orderedItemIds)))
        }

        override suspend fun reorderAll(orderedItemIds: List<Long>) {
            persist(QueueOps.reordered(items.value, orderedItemIds))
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

        override suspend fun moveItem(itemId: Long, targetId: Long) = Unit

        override suspend fun replaceQueue(songIds: List<Long>, contextType: String?, contextId: String?) {
            persist(songIds.map { newItem(it, QueueItemSource.APPEND) })
            playback.update {
                it.copy(
                    currentQueueItemId = items.value.firstOrNull()?.id,
                    positionMs = 0,
                    contextType = contextType,
                    contextId = contextId,
                )
            }
        }

        override suspend fun move(fromPosition: Int, toPosition: Int) {
            val current = items.value.toMutableList()
            if (fromPosition !in current.indices || toPosition !in current.indices) return
            current.add(toPosition, current.removeAt(fromPosition))
            persist(current)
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

        override suspend fun setCurrentItem(queueItemId: Long?, positionMs: Long) {
            playback.update { it.copy(currentQueueItemId = queueItemId, positionMs = positionMs) }
        }

        override suspend fun updatePosition(expectedItemId: Long, positionMs: Long) =
            setPosition(expectedItemId, positionMs)

        override suspend fun setPosition(queueItemId: Long, positionMs: Long) {
            playback.update { if (it.currentQueueItemId == queueItemId) it.copy(positionMs = positionMs) else it }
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
    internal class FakeSettingsRepository : SettingsRepository {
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

    internal class FakeLibraryRepository : LibraryRepository {
        val instrumentals = mutableMapOf<Long, String>()
        val stems = mutableMapOf<Long, List<Stem>>()
        val favorites = mutableMapOf<Long, Boolean>()
        val savedMixes = mutableMapOf<Long, SavedMix>()
        val profiles = MutableStateFlow<List<StemProfile>>(emptyList())

        val roots = MutableStateFlow<List<dev.trackforge.player.core.model.Root>>(emptyList())
        override fun observeRoots() = roots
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
        override suspend fun removeRoot(rootId: Long) = Unit
        override suspend fun rebindRoot(rootId: Long, treeUri: String) = false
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
