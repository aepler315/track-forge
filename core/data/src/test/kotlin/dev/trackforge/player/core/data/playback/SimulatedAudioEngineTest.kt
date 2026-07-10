package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SimulatedAudioEngineTest {

    @Test
    fun `prepare sets uri duration and start position without playing`() = runTest {
        val engine = SimulatedAudioEngine(backgroundScope)
        engine.prepare("content://doc/1", durationMs = 10_000, startPositionMs = 1_500)

        val state = engine.state.value
        assertThat(state.preparedUri).isEqualTo("content://doc/1")
        assertThat(state.durationMs).isEqualTo(10_000)
        assertThat(state.positionMs).isEqualTo(1_500)
        assertThat(state.isPlaying).isFalse()
        assertThat(state.ended).isFalse()
    }

    @Test
    fun `play advances position and ends at duration`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val engine = SimulatedAudioEngine(scope)

        engine.prepare("content://doc/1", durationMs = 1_000, startPositionMs = 0)
        engine.play()
        assertThat(engine.state.value.isPlaying).isTrue()

        // 5 × 200ms ticks → 1000ms, hits end.
        scope.advanceTimeBy(1_000)
        scope.runCurrent()

        val state = engine.state.value
        assertThat(state.positionMs).isEqualTo(1_000)
        assertThat(state.isPlaying).isFalse()
        assertThat(state.ended).isTrue()
    }

    @Test
    fun `seekTo clamps and clears ended flag when rewound`() = runTest {
        val engine = SimulatedAudioEngine(backgroundScope)
        engine.prepare("content://doc/1", durationMs = 5_000)
        engine.seekTo(10_000)
        assertThat(engine.state.value.positionMs).isEqualTo(5_000)
        assertThat(engine.state.value.ended).isTrue()

        engine.seekTo(100)
        assertThat(engine.state.value.positionMs).isEqualTo(100)
        assertThat(engine.state.value.ended).isFalse()
    }
}
