package dev.trackforge.player.core.data.playback

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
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

    @Test
    fun `prepare latches PREPARE_FALLBACK error when primary and URI-only prepare fail`() = runTest {
        val engine = engine()
        engine.prepare("content://doc/1", durationMs = 1_000)

        val error = engine.state.value.error
        assertThat(error).isNotNull()
        assertThat(error!!.stage).isEqualTo(EngineFailureStage.PREPARE_FALLBACK)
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
}