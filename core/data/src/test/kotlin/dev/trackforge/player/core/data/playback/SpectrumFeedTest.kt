package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpectrumFeedTest {

    private class TapEngine : AudioEngine {
        override val state: StateFlow<EnginePlaybackState> = MutableStateFlow(EnginePlaybackState())
        val enabledLog = mutableListOf<Boolean>()
        var reads = 0
        var available = true
        override fun setSpectrumEnabled(enabled: Boolean) { enabledLog += enabled }
        override fun readSpectrum(out: FloatArray, minHz: Float, maxHz: Float): Boolean {
            reads++
            if (!available) return false
            out.fill(-reads.toFloat())
            return true
        }
        override suspend fun prepare(uri: String, durationMs: Long, startPositionMs: Long) = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun release() = Unit
    }

    @Test
    fun `tap is on only while collected and frames are at most 30 per second`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val engine = TapEngine()
        val feed = SpectrumFeed(engine, dispatcher)
        val frames = mutableListOf<FloatArray>()

        val job = scope.launch { feed.frames(8, 10f, 24_000f).collect { frames += it } }
        scope.runCurrent()
        assertThat(engine.enabledLog).containsExactly(true)

        scope.advanceTimeBy(1_000)
        scope.runCurrent()
        assertThat(frames.size).isAtMost(30)
        assertThat(frames.size).isAtLeast(25)
        // Every frame is its own array (the overlay may hold one while the next is read).
        assertThat(frames.map { System.identityHashCode(it) }.toSet()).hasSize(frames.size)
        assertThat(frames.first()).hasLength(8)

        job.cancel()
        scope.runCurrent()
        assertThat(engine.enabledLog).containsExactly(true, false).inOrder()
    }

    @Test
    fun `no frames while the engine has no spectrum, and two consumers share one enable`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val engine = TapEngine().apply { available = false }
        val feed = SpectrumFeed(engine, dispatcher)
        var count = 0

        val a = scope.launch { feed.frames(4, 10f, 24_000f).collect { count++ } }
        val b = scope.launch { feed.frames(4, 10f, 24_000f).collect { count++ } }
        scope.advanceTimeBy(500)
        scope.runCurrent()
        assertThat(count).isEqualTo(0)
        assertThat(engine.reads).isGreaterThan(0)

        a.cancel()
        scope.runCurrent()
        assertThat(engine.enabledLog).containsExactly(true)
        b.cancel()
        scope.runCurrent()
        assertThat(engine.enabledLog).containsExactly(true, false).inOrder()
    }

    @Test
    fun `a consumer starting while the last one stops leaves the tap on`() {
        // Reviewer (BN-213): the last consumer's disable and a new consumer's enable must not
        // interleave. The engine holds the disable call until the new consumer has started.
        val disableEntered = java.util.concurrent.CountDownLatch(1)
        val releaseDisable = java.util.concurrent.CountDownLatch(1)
        val tapOn = java.util.concurrent.atomic.AtomicBoolean(false)
        val engine = object : AudioEngine {
            override val state: StateFlow<EnginePlaybackState> = MutableStateFlow(EnginePlaybackState())
            override fun setSpectrumEnabled(enabled: Boolean) {
                if (!enabled) {
                    disableEntered.countDown()
                    releaseDisable.await(5, java.util.concurrent.TimeUnit.SECONDS)
                }
                tapOn.set(enabled)
            }
            override fun readSpectrum(out: FloatArray, minHz: Float, maxHz: Float): Boolean = false
            override suspend fun prepare(uri: String, durationMs: Long, startPositionMs: Long) = Unit
            override fun play() = Unit
            override fun pause() = Unit
            override fun seekTo(positionMs: Long) = Unit
            override fun release() = Unit
        }
        val feed = SpectrumFeed(engine, kotlinx.coroutines.Dispatchers.Default)

        val first = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
            .launch { feed.frames(4, 10f, 24_000f).collect { } }
        kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { while (!tapOn.get()) kotlinx.coroutines.delay(5) } }
        first.cancel()
        assertThat(disableEntered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue()

        // A new consumer starts while the first is inside its disable call.
        val secondScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val second = secondScope.launch { feed.frames(4, 10f, 24_000f).collect { } }
        Thread.sleep(100)
        releaseDisable.countDown()
        kotlinx.coroutines.runBlocking { first.join() }
        Thread.sleep(100)

        assertThat(tapOn.get()).isTrue()
        second.cancel()
    }

    @Test
    fun `plot mapping spans the curve range and clamps`() {
        assertThat(SpectrumFeed.toPlotDb(0f, 24f)).isEqualTo(24f)
        assertThat(SpectrumFeed.toPlotDb(SpectrumFeed.FLOOR_DBFS, 24f)).isEqualTo(-24f)
        assertThat(SpectrumFeed.toPlotDb(-45f, 24f)).isWithin(1e-4f).of(0f)
        assertThat(SpectrumFeed.toPlotDb(-200f, 24f)).isEqualTo(-24f)
        assertThat(SpectrumFeed.toPlotDb(6f, 24f)).isEqualTo(24f)
    }
}
