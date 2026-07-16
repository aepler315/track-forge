package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.common.SilenceMeasure
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.data.output.AudioRouteMonitor
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.data.output.PlaybackDspBuilder
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackControllerTest {

    private fun controller(
        queue: FakeQueueRepository,
        engine: SimulatedAudioEngine,
        scope: TestScope,
    ): PlaybackController {
        val settings = FakeSettingsRepository()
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
        val practice = mockk<dev.trackforge.player.core.data.PracticeRepository>(relaxed = true)
        every { practice.observeState(any()) } returns flowOf(
            dev.trackforge.player.core.model.PracticeState(songId = 0),
        )
        return PlaybackController(
            queue, engine, settings, dsp, profiles, route, silence, practice, scope,
        )
    }

    @Test
    fun `playSong prepares engine and starts playback`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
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
    fun `skipToNext advances queue and prepares next song`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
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
    fun `pause clears playWhenReady and stops engine`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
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
            val insertIndex = current.indexOfLast { it.source == QueueItemSource.PLAY_NEXT } + 1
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

        override suspend fun move(fromPosition: Int, toPosition: Int) = Unit

        override suspend fun clear() {
            items.value = emptyList()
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

        private fun newItem(songId: Long, source: QueueItemSource) = QueueItem(
            id = nextId++,
            songId = songId,
            position = 0,
            source = source,
            addedAt = 0,
        )

        private fun persist(list: List<QueueItem>) {
            items.value = list.mapIndexed { index, item -> item.copy(position = index) }
        }
    }

    /** Registry defaults only — enough for prepare-time DSP config. */
    private class FakeSettingsRepository : SettingsRepository {
        private val defaults = mapOf(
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
        )

        override fun observeValue(key: String): Flow<String> =
            flowOf(defaults[key] ?: "")

        override suspend fun setValue(key: String, value: String) = Unit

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
}
