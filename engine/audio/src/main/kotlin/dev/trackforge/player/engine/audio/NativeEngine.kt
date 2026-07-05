package dev.trackforge.player.engine.audio

/**
 * Kotlin surface over libtrackforge_engine.so (§B/§C). Loading the library here
 * keeps the JNI boundary in one place; features never touch System.loadLibrary.
 */
object NativeEngine {

    init {
        System.loadLibrary("trackforge_engine")
    }

    /** Engine version string reported by the native side. */
    fun version(): String = nativeGetVersion()

    private external fun nativeGetVersion(): String
}
