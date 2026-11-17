package dev.trackforge.player.core.data.playback

import dev.trackforge.player.engine.audio.NativeEngine
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Loads the engine's native libraries (`NativeEngine.<clinit>`: ffmpeg, soxr, trackforge_engine,
 * about ten file reads and up to ~140 ms on the emulator) on a background thread at process start
 * (§21.1 [R21.1-10], BN-210).
 *
 * Before this, the first `NativeEngine` call came from the main thread (the controller's restore
 * path), so `System.loadLibrary` ran there under StrictMode. Started first thing in
 * `Application.onCreate`, the load overlaps Hilt injection and the first frame; a main-thread
 * caller that still arrives early waits on the JVM class-init lock instead of reading the disk
 * itself, and first play is never later than before.
 */
object NativeLibraryPreload {

    private val started = AtomicBoolean(false)

    /** Starts the load once per process; later calls return at once. Never throws. */
    fun start() {
        startOnce(started) {
            // Initialising the class runs its static loadLibrary block on this thread.
            Class.forName(NativeEngine::class.java.name, true, NativeEngine::class.java.classLoader)
        }
    }

    /**
     * Runs [load] once on a new daemon thread named [THREAD_NAME]. Failures (no native libraries on
     * the JVM, an ABI without prebuilts) are swallowed: the first real call reports them as before.
     * Returns the thread, or null when [gate] was already set.
     */
    internal fun startOnce(gate: AtomicBoolean, load: () -> Unit): Thread? {
        if (!gate.compareAndSet(false, true)) return null
        return Thread(
            {
                try {
                    load()
                } catch (_: Throwable) {
                    // UnsatisfiedLinkError / ExceptionInInitializerError: surfaced by the first real use.
                }
            },
            THREAD_NAME,
        ).apply {
            isDaemon = true
            start()
        }
    }

    const val THREAD_NAME = "tf-native-preload"
}
