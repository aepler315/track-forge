package dev.trackforge.player.engine.audio

/**
 * Build facts of the third-party native libraries this APK loaded (§19.16 [R19.16-01],
 * §21.3 [R21.3-48], [R21.3-49]; BN-195, BN-196).
 *
 * Loading the engine reads from disk, so call these off the main thread (StrictMode, BN-106).
 */
object NativeBuildInfo {

    /** FFmpeg's own statement of how the shipped libffmpeg.so was built. */
    data class Ffmpeg(
        /** `avutil_license()`: "LGPL version 2.1 or later" for an LGPL-only build. */
        val license: String,
        /** `avutil_configuration()`: the exact configure line of the shipped build. */
        val configuration: String,
        /** `av_version_info()`. */
        val version: String,
    )

    enum class ResamplerQuality(val nativeValue: Int) { FAST(0), BALANCED(1), AUDIOPHILE(2) }

    /** Null when libffmpeg.so is not packaged for this ABI or the engine cannot load. */
    fun ffmpeg(): Ffmpeg? = runCatching {
        NativeEngine.version() // loads libffmpeg, libsoxr and the engine
        nativeFfmpegInfo()?.takeIf { it.size == 3 }?.let { Ffmpeg(it[0], it[1], it[2]) }
    }.getOrNull()

    /** soxr's engine name for [quality] ("cr32s" is the SIMD single-precision engine). */
    fun soxrEngine(quality: ResamplerQuality): String? = runCatching {
        NativeEngine.version()
        nativeSoxrEngine(quality.nativeValue)
    }.getOrNull()

    private external fun nativeFfmpegInfo(): Array<String>?
    private external fun nativeSoxrEngine(quality: Int): String?
}
