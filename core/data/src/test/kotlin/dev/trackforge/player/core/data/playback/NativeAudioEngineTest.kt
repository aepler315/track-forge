package dev.trackforge.player.core.data.playback

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import android.content.ContentResolver
import android.content.Context
import android.os.ParcelFileDescriptor
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * §3.4 error-state gating: the native lib is absent on the Robolectric JVM, so every
 * [NativeEngine] call throws UnsatisfiedLinkError — exactly the log-only paths
 * [NativeAudioEngine] must convert into a latched [EnginePlaybackState.error].
 */
@RunWith(RobolectricTestRunner::class)
class NativeAudioEngineTest {

    private fun engine() = NativeAudioEngine(
        context = ApplicationProvider.getApplicationContext(),
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
    )

    private fun engine(resolver: ContentResolver) = NativeAudioEngine(
        context = mockk<Context> { every { contentResolver } returns resolver },
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
    )

    @Test
    fun `null and denied SAF opens reject incoming without successful preparation`() = runTest {
        for (denied in listOf(false, true)) {
            val resolver = mockk<ContentResolver>()
            every { resolver.openFileDescriptor(any(), "r") } answers {
                if (denied) throw SecurityException("denied") else null
            }
            val engine = engine(resolver)
            assertThat(engine.prepareIncomingStems(listOf(StemLaneSpec("content://doc/missing", 1000)), 1000, 0, "mix")).isFalse()
            assertThat(engine.state.value.error?.stage).isEqualTo(EngineFailureStage.STEMS)
            assertThat(engine.state.value.isPlaying).isFalse()
        }
    }

    @Test
    fun `partial SAF failure closes every previously opened descriptor`() = runTest {
        val resolver = mockk<ContentResolver>()
        val descriptor = mockk<ParcelFileDescriptor>(relaxed = true)
        every { resolver.openFileDescriptor(any(), "r") } returnsMany listOf(descriptor, null)
        val engine = engine(resolver)
        val lanes = listOf("first", "missing").map { StemLaneSpec("content://doc/$it", 1000) }
        assertThat(engine.prepareIncomingStems(lanes, 1000, 0, "mix")).isFalse()
        verify(exactly = 1) { descriptor.close() }
        assertThat(engine.state.value.error?.stage).isEqualTo(EngineFailureStage.STEMS)
    }

    @Test
    fun `cancelled incoming open closes descriptors and propagates cancellation`() = runTest {
        val resolver = mockk<ContentResolver>()
        val descriptor = mockk<ParcelFileDescriptor>(relaxed = true)
        var opens = 0
        every { resolver.openFileDescriptor(any(), "r") } answers {
            if (++opens == 1) descriptor else throw CancellationException("cancelled fixture")
        }
        val engine = engine(resolver)
        val lanes = listOf("first", "cancelled").map { StemLaneSpec("content://doc/$it", 1000) }
        var cancelled = false
        try { engine.prepareIncomingStems(lanes, 1000, 0, "mix") }
        catch (_: CancellationException) { cancelled = true }
        assertThat(cancelled).isTrue()
        verify(exactly = 1) { descriptor.close() }
        assertThat(engine.state.value.error).isNull()
    }

    @Test
    fun `all missing stems reject before opening or promoting a graph`() = runTest {
        val resolver = mockk<ContentResolver>()
        val engine = engine(resolver)
        assertThat(engine.prepareIncomingStems(emptyList(), 1000, 0, "mix")).isFalse()
        verify(exactly = 0) { resolver.openFileDescriptor(any(), "r") }
        assertThat(engine.state.value.error?.stage).isEqualTo(EngineFailureStage.STEMS)
    }

    @Test
    fun `prepare latches PREPARE error when native preparation fails`() = runTest {
        val engine = engine()
        engine.prepare("content://doc/1", durationMs = 1_000)

        val error = engine.state.value.error
        assertThat(error).isNotNull()
        assertThat(error!!.stage).isEqualTo(EngineFailureStage.PREPARE)
        assertThat(error.uri).isEqualTo("content://doc/1")
        assertThat(error.message).isNotEmpty()
    }

    @Test
    fun `prepareNext failure latches PREPARE_NEXT stage`() = runTest {
        val engine = engine()
        engine.prepareNext("content://doc/2", durationMs = 1_000)

        assertThat(engine.state.value.error?.stage).isEqualTo(EngineFailureStage.PREPARE_NEXT)
        assertThat(engine.state.value.error?.uri).isEqualTo("content://doc/2")
    }

    @Test
    fun `latest failure wins and polling sync preserves the latch`() = runTest {
        val engine = engine()
        engine.prepare("content://doc/1", durationMs = 1_000)
        engine.beginTransition(0)

        // beginTransition failure overwrites the prepare error; its trailing
        // syncFromNative poll must carry the latched error forward.
        val error = engine.state.value.error
        assertThat(error).isNotNull()
        assertThat(error!!.stage).isEqualTo(EngineFailureStage.TRANSITION)
    }

    @Test
    fun `promoteNextNow failure latches TRANSITION and reports no promotion`() = runTest {
        val engine = engine()
        assertThat(engine.promoteNextNow()).isFalse()
        assertThat(engine.state.value.error?.stage).isEqualTo(EngineFailureStage.TRANSITION)
    }

    @Test
    fun `configureOutput failure latches OUTPUT_STREAM`() = runTest {
        val engine = engine()
        engine.configureOutput(dev.trackforge.player.engine.audio.OutputConfig(bitDepth = 24))
        assertThat(engine.state.value.error?.stage).isEqualTo(EngineFailureStage.OUTPUT_STREAM)
    }

    @Test
    fun `stream info and route-lost polls degrade to safe defaults without the native lib`() = runTest {
        val engine = engine()
        assertThat(engine.outputInfo()).isEqualTo(dev.trackforge.player.engine.audio.OutputStreamInfo())
        assertThat(engine.takeRouteLost()).isFalse()
        engine.setWindowEnd(1_000)
        engine.setNextWindowEnd(2_000)
        assertThat(engine.state.value.error).isNull()
    }

    @Test
    fun `engine rate keeps the last known value when no stream reports one (R12-02 flag input)`() = runTest {
        val engine = engine()
        assertThat(engine.engineRateHz.value).isEqualTo(AudioEngine.DEFAULT_ENGINE_RATE_HZ)
        // No native lib: every rate read fails; the flow must not drop to 0.
        engine.configureOutput(dev.trackforge.player.engine.audio.OutputConfig())
        engine.seekTo(0)
        assertThat(engine.engineRateHz.value).isEqualTo(48_000)

        assertThat(AudioEngine.nextEngineRate(previous = 48_000, reportedHz = 96_000)).isEqualTo(96_000)
        assertThat(AudioEngine.nextEngineRate(previous = 96_000, reportedHz = 0)).isEqualTo(96_000)
        assertThat(AudioEngine.nextEngineRate(previous = 44_100, reportedHz = -1)).isEqualTo(44_100)
    }

    @Test
    fun `engines without a native stream expose the default rate`() {
        val sim = SimulatedAudioEngine(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
        assertThat(sim.engineRateHz.value).isEqualTo(AudioEngine.DEFAULT_ENGINE_RATE_HZ)
    }
}
