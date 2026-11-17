package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** BN-210: the native library load runs once, off the calling (main) thread, and never throws. */
class NativeLibraryPreloadTest {

    @Test
    fun `load runs once on a background thread`() {
        val gate = AtomicBoolean(false)
        val loadThread = AtomicReference<Thread>()
        var calls = 0
        val thread = NativeLibraryPreload.startOnce(gate) {
            calls++
            loadThread.set(Thread.currentThread())
        }
        thread!!.join(5_000)

        assertThat(loadThread.get()).isNotSameInstanceAs(Thread.currentThread())
        assertThat(loadThread.get().name).isEqualTo(NativeLibraryPreload.THREAD_NAME)
        assertThat(loadThread.get().isDaemon).isTrue()
        assertThat(NativeLibraryPreload.startOnce(gate) { calls++ }).isNull()
        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun `a failing load is swallowed`() {
        val thread = NativeLibraryPreload.startOnce(AtomicBoolean(false)) {
            throw UnsatisfiedLinkError("no trackforge_engine on the JVM")
        }
        thread!!.join(5_000)
        assertThat(thread.isAlive).isFalse()
    }
}
