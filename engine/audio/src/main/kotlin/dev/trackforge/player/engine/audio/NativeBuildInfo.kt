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
        /**
         * `<library>_license()` of every FFmpeg library the engine links, keyed by library name
         * ([FFMPEG_LIBRARIES]): avutil, avcodec, avformat and swresample (R21.3-48).
         */
        val libraryLicenses: Map<String, String>,
    ) {
        /**
         * Why this build is not LGPL-only, or empty when it is (R21.3-48): every linked library
         * must report [LGPL_LICENSE], and the configure line must disable GPL and nonfree code and
         * must not enable GPL, nonfree or version3 (LGPLv3) code.
         */
        fun lgplProblems(): List<String> = buildList {
            for (library in FFMPEG_LIBRARIES) {
                val reported = libraryLicenses[library]
                when {
                    reported == null -> add("${library}_license() was not read")
                    reported != LGPL_LICENSE -> add("${library}_license() reports \"$reported\", expected \"$LGPL_LICENSE\"")
                }
            }
            val flags = configuration.split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()
            for (flag in REQUIRED_FLAGS) if (flag !in flags) add("configure line lacks $flag")
            for (flag in FORBIDDEN_FLAGS) if (flag in flags) add("configure line has $flag")
        }
    }

    /** What `<library>_license()` returns for an LGPL-only FFmpeg build (no GPL, nonfree or version3). */
    const val LGPL_LICENSE = "LGPL version 2.1 or later"

    /** The FFmpeg libraries the engine links (decode_lane.cpp), in the JNI's order. */
    val FFMPEG_LIBRARIES = listOf("avutil", "avcodec", "avformat", "swresample")

    private val REQUIRED_FLAGS = listOf("--disable-gpl", "--disable-nonfree")
    private val FORBIDDEN_FLAGS = listOf("--enable-gpl", "--enable-nonfree", "--enable-version3")

    /** Builds [Ffmpeg] from the JNI array: the four licences in [FFMPEG_LIBRARIES] order, then configuration and version. */
    internal fun ffmpegFromNative(values: Array<String>?): Ffmpeg? {
        if (values == null || values.size != FFMPEG_LIBRARIES.size + 2) return null
        val licenses = FFMPEG_LIBRARIES.zip(values.take(FFMPEG_LIBRARIES.size)).toMap()
        return Ffmpeg(
            license = values[0],
            configuration = values[FFMPEG_LIBRARIES.size],
            version = values[FFMPEG_LIBRARIES.size + 1],
            libraryLicenses = licenses,
        )
    }

    enum class ResamplerQuality(val nativeValue: Int) { FAST(0), BALANCED(1), AUDIOPHILE(2) }

    /** Null when libffmpeg.so is not packaged for this ABI or the engine cannot load. */
    fun ffmpeg(): Ffmpeg? = runCatching {
        NativeEngine.version() // loads libffmpeg, libsoxr and the engine
        ffmpegFromNative(nativeFfmpegInfo())
    }.getOrNull()

    /** soxr's engine name for [quality] ("cr32s" is the SIMD single-precision engine). */
    fun soxrEngine(quality: ResamplerQuality): String? = runCatching {
        NativeEngine.version()
        nativeSoxrEngine(quality.nativeValue)
    }.getOrNull()

    private external fun nativeFfmpegInfo(): Array<String>?
    private external fun nativeSoxrEngine(quality: Int): String?
}
