package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.SilenceMeasure
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.data.output.AudioRouteMonitor
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.data.output.PlaybackDspBuilder
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.health.PlaybackHealthReporter
import dev.trackforge.player.core.data.scan.RootRecovery
import dev.trackforge.player.core.data.stats.ListenRecorder
import dev.trackforge.player.core.data.stats.ListeningClock
import dev.trackforge.player.core.data.stats.PlayEventRequest
import dev.trackforge.player.core.data.stats.StatsRepository
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.PlayEndReason
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * §21.3 transport-event and session-timeline tests at the controller level (M1 gate, §21.4
 * [R21.4-03]), driven by [SimulatedAudioEngine] under a virtual clock:
 * - [R21.3-15] consecutive boundaries → one item transition each; a decode error on item 2 of 3
 *   advances to item 3 (§8.3b [R8.3b-05]), three in a row stop;
 * - [R9.1-08] five nexts in a row advance five items;
 * - play / pause / seek / resume / skip / stop: event order, position continuity, and the §14
 *   listen each load closes (SKIP with skippedAtMs, NATURAL, STOP), recorded through a real
 *   [ListenRecorder];
 * - [R21.3-17] / [R9.1-01] / [R9.1-02] session timeline composition and uids ([SessionTimeline]).
 *
 * The simulated engine advances in 200 ms ticks, so "100 ms apart" (R21.3-15) is exercised as
 * one tick apart; the audible-frame metadata flip uses the events' presentation times (BN-233).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TransportEventsTest {

    private class Rig(val scope: TestScope) {
        /** Library Health decode-failure records (§8.3b R8.3b-05), in order. */
        val healthRecords = mutableListOf<Pair<Long, String>>()
        private val health = object : PlaybackHealthReporter {
            override suspend fun recordDecodeFailure(song: Song, playedUri: String) {
                healthRecords += song.id to playedUri
            }
        }
        val queue = PlaybackControllerTest.FakeQueueRepository()
        val engine = SimulatedAudioEngine(scope)
        val library = PlaybackControllerTest.FakeLibraryRepository().apply {
            folders.value = listOf(Folder(id = 1, rootId = 1, relPath = "Music"))
        }
        val settings = PlaybackControllerTest.FakeSettingsRepository()
        val events = mutableListOf<PlayEventRequest>()
        private val stats = mockk<StatsRepository> {
            coEvery { recordPlayEvent(any()) } answers { events += firstArg<PlayEventRequest>() }
        }
        private val privacySettings = mockk<SettingsRepository> {
            every { observeValue(any()) } returns MutableStateFlow("")
        }
        private val privacy = PrivacyController(privacySettings, library, scope)

        /** Listening time follows the virtual clock, so msListened is exact. */
        private val clock = object : ListeningClock() {
            override fun nowMs(): Long = scope.testScheduler.currentTime
        }
        val listens = ListenRecorder(stats, privacy, library, scope, clock)
        val controller: PlaybackController

        init {
            val eq = EqPresetStore(settings)
            val dsp = PlaybackDspBuilder(settings, eq, ReverbPresetStore(settings))
            val route = mockk<AudioRouteMonitor>(relaxed = true)
            every { route.deviceKey } returns MutableStateFlow("SPEAKER")
            val silence = mockk<SilenceScanner>(relaxed = true)
            coEvery { silence.measure(any(), any(), any(), any(), any()) } returns SilenceMeasure()
            val practice = mockk<PracticeRepository>(relaxed = true)
            every { practice.observeState(any()) } returns flowOf(PracticeState(songId = 0))
            every { practice.observeLoops(any()) } returns flowOf(emptyList())
            controller = PlaybackController(
                queue, library, engine, settings, dsp, OutputProfileStore(settings), route, silence, practice,
                listens, scope, RootRecovery.None, health,
            )
        }

        fun songs(count: Int, durationMs: Long): List<Song> = (1..count).map { song(it.toLong(), durationMs) }
            .also { list -> queue.seedSongs(*list.toTypedArray()) }

        fun currentId(): Long? = controller.session.value.currentEntry?.song?.id
    }

    @Test
    fun `play pause seek resume skip natural stop keep positions continuous and close each listen once`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val (a, b, c) = rig.songs(3, 10_000)
        rig.controller.playSongIds(listOf(a.id, b.id, c.id))
        scope.runCurrent()
        assertThat(rig.engine.state.value.isPlaying).isTrue()

        scope.advanceTimeBy(3_000)
        scope.runCurrent()
        assertThat(rig.engine.state.value.positionMs).isEqualTo(3_000L)

        // Pause holds the position; time paused is not listening time.
        rig.controller.pause()
        scope.runCurrent()
        scope.advanceTimeBy(5_000)
        scope.runCurrent()
        assertThat(rig.engine.state.value.isPlaying).isFalse()
        assertThat(rig.engine.state.value.positionMs).isEqualTo(3_000L)

        // A seek while paused lands exactly and does not start playback.
        rig.controller.seekTo(1_000L)
        scope.runCurrent()
        scope.advanceTimeBy(2_000)
        scope.runCurrent()
        assertThat(rig.engine.state.value.isPlaying).isFalse()
        assertThat(rig.engine.state.value.positionMs).isEqualTo(1_000L)
        assertThat(rig.controller.session.value.positionMs).isEqualTo(1_000L)
        assertThat(rig.events).isEmpty()  // pause and seek close nothing

        // Resume continues from the seek target, monotonically.
        val positions = mutableListOf<Long>()
        val watch = scope.launch {
            rig.engine.state.map { it.positionMs }.distinctUntilChanged().collect { positions += it }
        }
        rig.controller.play()
        scope.runCurrent()
        scope.advanceTimeBy(1_000)
        scope.runCurrent()
        watch.cancel()
        assertThat(positions.first()).isEqualTo(1_000L)
        assertThat(positions).isInOrder()
        assertThat(rig.engine.state.value.positionMs).isEqualTo(2_000L)

        // Manual skip: one SKIP for a, at its position, with only the played time counted.
        rig.controller.skipToNext()
        scope.runCurrent()
        assertThat(rig.currentId()).isEqualTo(b.id)
        assertThat(rig.engine.state.value.positionMs).isEqualTo(0L)
        assertThat(rig.events.map { it.songId }).containsExactly(a.id)
        with(rig.events.single()) {
            assertThat(endReason).isEqualTo(PlayEndReason.SKIP)
            assertThat(skippedAtMs).isEqualTo(2_000L)
            assertThat(msListened).isEqualTo(4_000L)  // 3 s + 1 s; the paused 7 s are excluded
        }

        // b plays to its end: the gapless promotion closes b as NATURAL and opens c.
        scope.advanceTimeBy(10_400)
        scope.runCurrent()
        assertThat(rig.currentId()).isEqualTo(c.id)
        assertThat(rig.engine.promotions).isAtLeast(1)

        scope.advanceTimeBy(1_000)
        scope.runCurrent()
        rig.controller.stop()
        scope.runCurrent()

        assertThat(rig.events.map { it.songId }).containsExactly(a.id, b.id, c.id).inOrder()
        assertThat(rig.events.map { it.endReason })
            .containsExactly(PlayEndReason.SKIP, PlayEndReason.NATURAL, PlayEndReason.STOP).inOrder()
        assertThat(rig.events.map { it.skippedAtMs }).containsExactly(2_000L, null, null).inOrder()
        assertThat(rig.events[1].msListened).isIn(com.google.common.collect.Range.closed(9_800L, 10_400L))
        assertThat(rig.events[2].msListened).isIn(com.google.common.collect.Range.closed(1_000L, 1_600L))
        assertThat(rig.events.map { it.sessionId }.toSet()).hasSize(1)
        assertThat(rig.events.map { it.startedAt }).isInOrder()
        assertThat(rig.engine.state.value.preparedUri).isNull()  // stop released the engine
    }

    @Test
    fun `two gapless boundaries one tick apart give two item transitions`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        // 200 ms tracks: each boundary is one engine tick after the previous one.
        val (a, b, c) = rig.songs(3, 200)
        val visited = mutableListOf<Long?>()
        val watch = scope.launch {
            rig.controller.session.map { it.currentEntry?.song?.id }.distinctUntilChanged().collect { visited += it }
        }
        rig.controller.playSongIds(listOf(a.id, b.id, c.id))
        scope.runCurrent()
        repeat(10) {
            scope.advanceTimeBy(100)
            scope.runCurrent()
        }
        watch.cancel()
        assertThat(visited.filterNotNull()).containsExactly(a.id, b.id, c.id).inOrder()
        // At one-tick spacing the second join may miss its prefetch window and fall back to the
        // hard prepare at the natural end; either way it is its own transition, never merged.
        assertThat(rig.engine.promotions).isAtLeast(1)
        assertThat(rig.engine.promotions + rig.engine.endedCount).isAtLeast(2)
        // Each boundary closed exactly one listen, as a natural end, in order.
        assertThat(rig.events.take(2).map { it.songId }).containsExactly(a.id, b.id).inOrder()
        assertThat(rig.events.take(2).map { it.endReason }).containsExactly(PlayEndReason.NATURAL, PlayEndReason.NATURAL)
    }

    @Test
    fun `a decode error on item 2 of 3 advances to item 3`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val (a, b, c) = rig.songs(3, 1_000)
        rig.engine.failingUris = setOf(b.docUri)
        rig.controller.playSongIds(listOf(a.id, b.id, c.id))
        scope.runCurrent()
        scope.advanceTimeBy(1_400)
        scope.runCurrent()

        assertThat(rig.engine.preparedUris).contains(b.docUri)
        assertThat(rig.currentId()).isEqualTo(c.id)
        assertThat(rig.engine.state.value.preparedUri).isEqualTo(c.docUri)
        assertThat(rig.engine.state.value.isPlaying).isTrue()
        assertThat(rig.engine.state.value.error).isNull()
        assertThat(rig.controller.session.value.playWhenReady).isTrue()
        // No listen is recorded for the item that never played.
        assertThat(rig.events.map { it.songId }).containsExactly(a.id)
    }

    @Test
    fun `a failed pre-open of the next item does not stop the current listen accruing`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val (a, b) = rig.songs(2, 10_000)
        rig.engine.failingUris = setOf(b.docUri)
        rig.controller.playSongIds(listOf(a.id, b.id))
        scope.runCurrent()
        scope.advanceTimeBy(10_600)
        scope.runCurrent()

        // b's pre-open failed while a was still playing (PREPARE_NEXT latched), then a ended.
        assertThat(rig.events.map { it.songId }.first()).isEqualTo(a.id)
        assertThat(rig.events.first().endReason).isEqualTo(PlayEndReason.NATURAL)
        assertThat(rig.events.first().msListened).isIn(com.google.common.collect.Range.closed(9_800L, 10_400L))
    }

    @Test
    fun `three decode errors in a row stop with the error latched`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val songs = rig.songs(5, 1_000)
        rig.engine.failingUris = songs.subList(1, 4).map { it.docUri }.toSet()
        rig.controller.playSongIds(songs.map { it.id })
        scope.runCurrent()
        scope.advanceTimeBy(1_400)
        scope.runCurrent()

        assertThat(rig.currentId()).isEqualTo(songs[3].id)
        assertThat(rig.engine.preparedUris.count { it in rig.engine.failingUris }).isEqualTo(3)
        assertThat(rig.engine.preparedUris).doesNotContain(songs[4].docUri)
        assertThat(rig.controller.session.value.playWhenReady).isFalse()
        assertThat(rig.controller.engineError.value?.stage).isEqualTo(EngineFailureStage.PREPARE)
    }

    @Test
    fun `a good item between failures resets the consecutive count`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val songs = rig.songs(6, 1_000)
        // Fail, fail, play, fail, fail: never three in a row, so playback reaches the end.
        rig.engine.failingUris = listOf(0, 1, 3, 4).map { songs[it].docUri }.toSet()
        rig.controller.playSongIds(songs.map { it.id })
        scope.runCurrent()
        assertThat(rig.currentId()).isEqualTo(songs[2].id)
        scope.advanceTimeBy(1_400)
        scope.runCurrent()
        assertThat(rig.currentId()).isEqualTo(songs[5].id)
        assertThat(rig.engine.state.value.isPlaying).isTrue()
    }

    /** R21.3-15 / R8.3b-03: the item transition happens at the boundary's presentation time. */
    @Test
    fun `metadata flips at the audible frame, not at the decoder switch`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        rig.engine.nanoClock = { scope.testScheduler.currentTime * 1_000_000L }
        rig.engine.outputLatencyMs = 300
        val (a, b) = rig.songs(2, 1_000)
        rig.controller.playSongIds(listOf(a.id, b.id))
        scope.runCurrent()
        var waited = 0
        while (rig.engine.promotions == 0 && waited < 3_000) {
            scope.advanceTimeBy(20)
            scope.runCurrent()
            waited += 20
        }
        assertThat(rig.engine.promotions).isEqualTo(1)
        val boundary = rig.engine.emittedEvents.last { it.type == TransportEvent.Type.TrackBoundary }
        val audibleAtMs = boundary.presentationNanos / 1_000_000L
        // The decoder is on b already; the session keeps a until b is audible.
        assertThat(rig.engine.state.value.preparedUri).isEqualTo(b.docUri)
        assertThat(rig.currentId()).isEqualTo(a.id)
        scope.advanceTimeBy(audibleAtMs - 10 - scope.testScheduler.currentTime)
        scope.runCurrent()
        assertThat(rig.currentId()).isEqualTo(a.id)
        scope.advanceTimeBy(20)
        scope.runCurrent()
        assertThat(rig.currentId()).isEqualTo(b.id)
    }

    /** R8.3b-05 (BN-231/BN-233): the engine cuts to the pre-opened next item itself; Health records a. */
    @Test
    fun `a mid-track decode error with the next item pre-opened advances at once and records it`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val (a, b, c) = rig.songs(3, 1_000)
        rig.engine.midTrackFailures = mapOf(a.docUri to 600L)
        rig.controller.playSongIds(listOf(a.id, b.id, c.id))
        scope.runCurrent()
        scope.advanceTimeBy(700)
        scope.runCurrent()

        assertThat(rig.currentId()).isEqualTo(b.id)
        assertThat(rig.engine.state.value.preparedUri).isEqualTo(b.docUri)
        assertThat(rig.engine.state.value.isPlaying).isTrue()
        assertThat(rig.engine.state.value.error).isNull()
        assertThat(rig.engine.preparedUris).doesNotContain(b.docUri) // no hard prepare: the engine joined
        assertThat(rig.healthRecords).containsExactly(a.id to a.docUri)
        val types = rig.engine.emittedEvents.map { it.type }
        val err = types.indexOf(TransportEvent.Type.DecodeError)
        assertThat(err).isAtLeast(0)
        assertThat(types[err + 1]).isEqualTo(TransportEvent.Type.TrackBoundary)
        assertThat(rig.controller.session.value.playWhenReady).isTrue()
    }

    /** R8.3b-05: no next item open yet — the engine stops and reports; the host hard-cuts. */
    @Test
    fun `a mid-track decode error before the pre-open hard-cuts to the next item and records it`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val (a, b) = rig.songs(2, 60_000)
        rig.engine.midTrackFailures = mapOf(a.docUri to 1_000L)
        rig.controller.playSongIds(listOf(a.id, b.id))
        scope.runCurrent()
        scope.advanceTimeBy(1_500)
        scope.runCurrent()

        assertThat(rig.currentId()).isEqualTo(b.id)
        assertThat(rig.engine.state.value.preparedUri).isEqualTo(b.docUri)
        assertThat(rig.engine.state.value.isPlaying).isTrue()
        assertThat(rig.engine.state.value.error).isNull()
        assertThat(rig.healthRecords).containsExactly(a.id to a.docUri)
        assertThat(rig.controller.session.value.playWhenReady).isTrue()
    }

    @Test
    fun `three mid-track decode errors in a row stop playback`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val songs = rig.songs(5, 60_000)
        rig.engine.midTrackFailures = songs.take(3).associate { it.docUri to 400L }
        rig.controller.playSongIds(songs.map { it.id })
        scope.runCurrent()
        repeat(10) {
            scope.advanceTimeBy(500)
            scope.runCurrent()
        }

        assertThat(rig.currentId()).isEqualTo(songs[2].id)
        assertThat(rig.engine.preparedUris).doesNotContain(songs[3].docUri)
        assertThat(rig.controller.session.value.playWhenReady).isFalse()
        assertThat(rig.healthRecords.map { it.first }).containsExactly(songs[0].id, songs[1].id, songs[2].id).inOrder()
    }

    /** R8.3b-05: three engine cuts in a row (each next item pre-opened) stop with the error latched. */
    @Test
    fun `three mid-track decode errors cut by the engine stop with the error latched`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val songs = rig.songs(5, 1_000)
        rig.engine.midTrackFailures = songs.take(3).associate { it.docUri to 600L }
        rig.controller.playSongIds(songs.map { it.id })
        scope.runCurrent()
        repeat(10) {
            scope.advanceTimeBy(500)
            scope.runCurrent()
        }

        val advanced = rig.engine.emittedEvents.filter { it.type == TransportEvent.Type.DecodeError }
        assertThat(advanced.map { it.decodeErrorAdvanced }).containsExactly(true, true, true)
        assertThat(rig.engine.preparedUris).containsNoneOf(songs[1].docUri, songs[2].docUri, songs[3].docUri)
        assertThat(rig.healthRecords.map { it.first }).containsExactly(songs[0].id, songs[1].id, songs[2].id).inOrder()
        assertThat(rig.controller.session.value.playWhenReady).isFalse()
        assertThat(rig.engine.state.value.isPlaying).isFalse()
        assertThat(rig.controller.engineError.value?.stage).isEqualTo(EngineFailureStage.PREPARE)
        assertThat(rig.currentId()).isEqualTo(songs[2].id)
    }

    /** BN-232: an EndOfStream drained before the engine's ended flag is raised still advances. */
    @Test
    fun `an end of stream delivered before the ended flag still advances`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        rig.engine.endedFlagLagMs = 150
        // One item: nothing is pre-opened, so the end arrives as EndOfStream (no boundary).
        val a = rig.songs(1, 1_000).single()
        rig.controller.playSongIds(listOf(a.id))
        scope.runCurrent()
        scope.advanceTimeBy(1_100)
        scope.runCurrent()
        // The event was handled before the flag rose: the item still ended naturally.
        assertThat(rig.engine.endedCount).isEqualTo(1)
        assertThat(rig.events.map { it.songId to it.endReason }).containsExactly(a.id to PlayEndReason.NATURAL)
    }

    /** R21.3-15 with real output latency: boundaries adopted late are still one transition each. */
    @Test
    fun `boundaries one tick apart under 300 ms output latency give two item transitions`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        rig.engine.nanoClock = { scope.testScheduler.currentTime * 1_000_000L }
        rig.engine.outputLatencyMs = 300
        val (a, b, c) = rig.songs(3, 200)
        val visited = mutableListOf<Long?>()
        val watch = scope.launch {
            rig.controller.session.map { it.currentEntry?.song?.id }.distinctUntilChanged().collect { visited += it }
        }
        rig.controller.playSongIds(listOf(a.id, b.id, c.id))
        scope.runCurrent()
        repeat(20) {
            scope.advanceTimeBy(100)
            scope.runCurrent()
        }
        watch.cancel()
        assertThat(visited.filterNotNull()).containsExactly(a.id, b.id, c.id).inOrder()
        assertThat(rig.events.take(2).map { it.songId }).containsExactly(a.id, b.id).inOrder()
    }

    @Test
    fun `a prepare-time decode error is recorded in Library Health too`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val (a, b) = rig.songs(2, 1_000)
        rig.engine.failingUris = setOf(a.docUri)
        rig.controller.playSongIds(listOf(a.id, b.id))
        scope.runCurrent()
        assertThat(rig.currentId()).isEqualTo(b.id)
        assertThat(rig.healthRecords).containsExactly(a.id to a.docUri)
    }

    @Test
    fun `five nexts in a row advance five items`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val songs = rig.songs(7, 60_000)
        rig.controller.playSongIds(songs.map { it.id })
        scope.runCurrent()
        repeat(5) { rig.controller.skipToNext() }
        scope.runCurrent()
        assertThat(rig.currentId()).isEqualTo(songs[5].id)
        assertThat(rig.engine.state.value.preparedUri).isEqualTo(songs[5].docUri)
    }

    @Test
    fun `seek while playing continues from the target without a reset`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val (a) = rig.songs(2, 30_000)
        rig.controller.playSongIds(listOf(a.id, 2L))
        scope.runCurrent()
        scope.advanceTimeBy(2_000)
        scope.runCurrent()
        rig.controller.seekTo(20_000L)
        scope.runCurrent()
        val positions = mutableListOf<Long>()
        val watch = scope.launch {
            rig.engine.state.map { it.positionMs }.distinctUntilChanged().collect { positions += it }
        }
        scope.runCurrent()
        scope.advanceTimeBy(1_000)
        scope.runCurrent()
        watch.cancel()
        assertThat(positions.first()).isEqualTo(20_000L)
        assertThat(positions).isInOrder()
        assertThat(positions.last()).isEqualTo(21_000L)
        assertThat(rig.currentId()).isEqualTo(a.id)
        assertThat(rig.events).isEmpty()  // a seek is not a skip
    }

    // --- §9.1 session timeline -------------------------------------------------------------

    @Test
    fun `timeline composes H history, current, explicit queue and K context items with unique uids`() {
        val history = (1..15).map { entry(it.toLong(), songId = it.toLong(), QueueItemSource.CONTEXT) }
        val current = entry(16, songId = 7, QueueItemSource.CONTEXT)
        // The explicit queue holds the current song again (a duplicate) and another song twice.
        val explicit = listOf(
            entry(17, songId = 7, QueueItemSource.PLAY_NEXT),
            entry(18, songId = 3, QueueItemSource.APPEND),
            entry(19, songId = 3, QueueItemSource.APPEND),
        )
        val context = (0 until 50_000).map { entry(100L + it, songId = (it % 4_000).toLong(), QueueItemSource.CONTEXT) }
        val queue = history + current + explicit + context

        val items = SessionTimeline.compose(queue, currentQueueItemId = 16)

        val h = SessionTimeline.HISTORY
        val k = SessionTimeline.LOOKAHEAD
        assertThat(items.size).isAtMost(h + 1 + explicit.size + k)
        assertThat(items.size).isEqualTo(h + 1 + explicit.size + k)
        assertThat(items.map { it.uid }.toSet()).hasSize(items.size)  // R9.1-02: no collisions
        assertThat(items.map { it.queueItemId }.take(h)).containsExactlyElementsIn((6L..15L).toList()).inOrder()
        assertThat(items[h].queueItemId).isEqualTo(16L)
        assertThat(items.subList(h + 1, h + 4).map { it.queueItemId }).containsExactly(17L, 18L, 19L).inOrder()
        assertThat(items.drop(h + 4).map { it.queueItemId }).containsExactlyElementsIn((100L until 150L).toList()).inOrder()
        // mediaId stays the song: the duplicate shares it, the uid does not.
        assertThat(items[h].mediaId).isEqualTo(items[h + 1].mediaId)
        assertThat(items[h].uid).isNotEqualTo(items[h + 1].uid)
    }

    @Test
    fun `timeline keeps explicit rows that sit beyond the context look-ahead`() {
        val queue = listOf(entry(1, 1, QueueItemSource.CONTEXT)) +
            (2L..80L).map { entry(it, it, QueueItemSource.CONTEXT) } +
            entry(81, 5, QueueItemSource.APPEND)
        val items = SessionTimeline.compose(queue, currentQueueItemId = 1, history = 10, lookahead = 50)
        assertThat(items.map { it.queueItemId }).contains(81L)
        assertThat(items.size).isEqualTo(1 + 50 + 1)
        assertThat(SessionTimeline.compose(queue, currentQueueItemId = 999)).isEmpty()
    }

    @Test
    fun `controller duplicate rows get distinct timeline uids`() = runTest {
        val scope = TestScope(StandardTestDispatcher())
        val rig = Rig(scope)
        val (a, b) = rig.songs(2, 60_000)
        rig.controller.playSongIds(listOf(a.id, a.id, b.id))
        scope.runCurrent()
        val first = rig.controller.session.value
        rig.controller.skipToNext()
        scope.runCurrent()
        val second = rig.controller.session.value
        assertThat(second.currentEntry?.song?.id).isEqualTo(a.id)
        assertThat(SessionTimeline.uid(second.currentEntry!!.queueItem))
            .isNotEqualTo(SessionTimeline.uid(first.currentEntry!!.queueItem))
        val items = SessionTimeline.compose(second.queue, second.playbackState.currentQueueItemId)
        assertThat(items.map { it.mediaId }).containsExactly("1", "1", "2").inOrder()
        assertThat(items.map { it.uid }.toSet()).hasSize(3)
    }

    private fun entry(id: Long, songId: Long, source: QueueItemSource) =
        QueueEntry(QueueItem(id = id, songId = songId, position = 0, source = source), song(songId, 1_000))

    private companion object {
        fun song(id: Long, durationMs: Long) = Song(
            id = id,
            folderId = 1,
            normKey = "key/$id",
            fileName = "song$id.flac",
            docUri = "content://song/$id",
            title = "Song $id",
            artist = "Artist",
            albumArtist = null,
            album = "Album",
            durationMs = durationMs,
            addedAt = 0,
            fileMtime = 0,
            fileSize = 0,
        )
    }
}
