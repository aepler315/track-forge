package dev.trackforge.player.engine.audio

/**
 * Kotlin surface over libtrackforge_engine.so (§B/§C). Loading the library here
 * keeps the JNI boundary in one place; features never touch System.loadLibrary.
 *
 * M1: transport + Oboe + SPSC decode lane. WAV PCM plays via the interim decoder;
 * FFmpeg replaces/extends that backend when third_party/ffmpeg prebuilts are present
 * without changing these method signatures.
 */
object NativeEngine {

    init {
        // LGPL deps are optional DT_NEEDED of the engine; load them first when present
        // so the dynamic linker resolves symbols on all OEMs.
        try {
            System.loadLibrary("ffmpeg")
        } catch (_: UnsatisfiedLinkError) {
            // Prebuilts missing for this ABI — WAV interim path only.
        }
        try {
            System.loadLibrary("soxr")
        } catch (_: UnsatisfiedLinkError) {
            // Prebuilts missing — linear rate-match fallback.
        }
        System.loadLibrary("trackforge_engine")
    }

    fun version(): String = nativeGetVersion()

    fun prepare(uri: String, durationMs: Long, startPositionMs: Long = 0L) {
        nativePrepare(uri, durationMs, startPositionMs)
    }

    /**
     * Prepare with a seekable FD. Takes ownership of [fd] — do not close it after
     * calling; pass [ParcelFileDescriptor.detachFd] or a dup.
     */
    fun prepareFd(fd: Int, uri: String, durationMs: Long, startPositionMs: Long = 0L) {
        nativePrepareFd(fd, uri, durationMs, startPositionMs)
    }

    fun play() = nativePlay()
    fun pause() = nativePause()
    fun seekTo(positionMs: Long) = nativeSeek(positionMs)
    fun release() = nativeRelease()

    fun positionMs(): Long = nativeGetPositionMs()
    fun durationMs(): Long = nativeGetDurationMs()
    fun isPlaying(): Boolean = nativeIsPlaying()
    fun isEnded(): Boolean = nativeIsEnded()

    /** §21.3 null-test entry: unity DSP must be bit-exact for the given float buffer. */
    fun dspUnityIsBitExact(samples: FloatArray): Boolean = nativeDspUnityIsBitExact(samples)

    private external fun nativeGetVersion(): String
    private external fun nativePrepare(uri: String, durationMs: Long, startPositionMs: Long)
    private external fun nativePrepareFd(fd: Int, uri: String, durationMs: Long, startPositionMs: Long)
    private external fun nativePlay()
    private external fun nativePause()
    private external fun nativeSeek(positionMs: Long)
    private external fun nativeRelease()
    private external fun nativeGetPositionMs(): Long
    private external fun nativeGetDurationMs(): Long
    private external fun nativeIsPlaying(): Boolean
    private external fun nativeIsEnded(): Boolean
    private external fun nativeDspUnityIsBitExact(samples: FloatArray): Boolean
}
