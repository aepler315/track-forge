package dev.trackforge.player.engine.audio

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * Host half of the runtime licence check (§21.3 [R21.3-48]): how the JNI array becomes
 * [NativeBuildInfo.Ffmpeg] and how [NativeBuildInfo.Ffmpeg.lgplProblems] judges it. No native code
 * runs here; NativeBuildInfoTest (instrumented) reads the real strings from the shipped libffmpeg.so.
 */
class NativeBuildInfoLicenceTest {

    private val lgpl = NativeBuildInfo.LGPL_LICENSE
    private val configure = "--target-os=android --disable-gpl --disable-nonfree --enable-shared"

    private fun nativeArray(
        avutil: String = lgpl,
        avcodec: String = lgpl,
        avformat: String = lgpl,
        swresample: String = lgpl,
        configuration: String = configure,
        version: String = "7.1",
    ) = arrayOf(avutil, avcodec, avformat, swresample, configuration, version)

    @Test
    fun theJniArrayMapsEachLicenceToItsLibrary() {
        val ffmpeg = NativeBuildInfo.ffmpegFromNative(nativeArray(avcodec = "codec", avformat = "format", swresample = "swr"))!!
        assertThat(ffmpeg.license).isEqualTo(lgpl)
        assertThat(ffmpeg.libraryLicenses).containsExactly(
            "avutil", lgpl, "avcodec", "codec", "avformat", "format", "swresample", "swr",
        ).inOrder()
        assertThat(ffmpeg.configuration).isEqualTo(configure)
        assertThat(ffmpeg.version).isEqualTo("7.1")
    }

    @Test
    fun anArrayOfTheWrongShapeIsNotTrusted() {
        assertThat(NativeBuildInfo.ffmpegFromNative(null)).isNull()
        // The pre-R21.3-48 shape {licence, configuration, version} must not be misread.
        assertThat(NativeBuildInfo.ffmpegFromNative(arrayOf(lgpl, configure, "7.1"))).isNull()
        assertThat(NativeBuildInfo.ffmpegFromNative(nativeArray() + "extra")).isNull()
    }

    @Test
    fun anLgplOnlyBuildHasNoProblems() {
        assertThat(NativeBuildInfo.ffmpegFromNative(nativeArray())!!.lgplProblems()).isEmpty()
    }

    @Test
    fun eachLibraryIsJudgedOnItsOwnLicence() {
        // FFmpeg's GPL and LGPLv3 strings, as configure writes them for --enable-gpl / --enable-version3.
        val gpl = "GPL version 2 or later"
        val lgplv3 = "LGPL version 3 or later"
        for (library in NativeBuildInfo.FFMPEG_LIBRARIES) {
            val array = when (library) {
                "avutil" -> nativeArray(avutil = gpl)
                "avcodec" -> nativeArray(avcodec = gpl)
                "avformat" -> nativeArray(avformat = gpl)
                else -> nativeArray(swresample = gpl)
            }
            assertThat(NativeBuildInfo.ffmpegFromNative(array)!!.lgplProblems())
                .containsExactly("${library}_license() reports \"$gpl\", expected \"$lgpl\"")
        }
        assertThat(NativeBuildInfo.ffmpegFromNative(nativeArray(avcodec = lgplv3))!!.lgplProblems()).hasSize(1)
    }

    @Test
    fun aMissingLibraryLicenceIsAProblem() {
        val ffmpeg = NativeBuildInfo.Ffmpeg(lgpl, configure, "7.1", mapOf("avutil" to lgpl))
        assertThat(ffmpeg.lgplProblems()).containsExactly(
            "avcodec_license() was not read",
            "avformat_license() was not read",
            "swresample_license() was not read",
        )
    }

    @Test
    fun theConfigureLineMustDisableGplAndNonfreeAndEnableNeitherNorVersion3() {
        val missing = NativeBuildInfo.ffmpegFromNative(nativeArray(configuration = "--target-os=android  --enable-shared"))!!
        assertThat(missing.lgplProblems()).containsExactly(
            "configure line lacks --disable-gpl",
            "configure line lacks --disable-nonfree",
        )
        val enabled = NativeBuildInfo.ffmpegFromNative(
            nativeArray(configuration = "$configure --enable-gpl --enable-nonfree --enable-version3"),
        )!!
        assertThat(enabled.lgplProblems()).containsExactly(
            "configure line has --enable-gpl",
            "configure line has --enable-nonfree",
            "configure line has --enable-version3",
        )
    }
}
