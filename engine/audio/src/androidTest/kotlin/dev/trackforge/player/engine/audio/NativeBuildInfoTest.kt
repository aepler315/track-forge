package dev.trackforge.player.engine.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Runtime half of the licence and packaging gates on a device (§21.3 [R21.3-48], [R21.3-49];
 * BN-195, BN-196). The build-time gates read the same facts from the APK; this checks what the
 * dynamic linker actually loaded. Runs with `:engine:audio:connectedDebugAndroidTest`.
 */
class NativeBuildInfoTest {

    @Test
    fun ffmpegReportsAnLgplOnlyBuildAtRuntime() {
        val ffmpeg = NativeBuildInfo.ffmpeg()
        assertThat(ffmpeg).isNotNull()
        assertThat(ffmpeg!!.license).isEqualTo("LGPL version 2.1 or later")
        val flags = ffmpeg.configuration.split(Regex("\\s+")).toSet()
        assertThat(flags).containsAtLeast("--disable-gpl", "--disable-nonfree")
        assertThat(flags).containsNoneOf("--enable-gpl", "--enable-nonfree", "--enable-version3")
        assertThat(ffmpeg.version).isNotEmpty()
        assertThat(ffmpeg.lgplProblems()).isEmpty()
    }

    @Test
    fun everyLinkedFfmpegLibraryReportsLgplAtRuntime() {
        // R21.3-48 names avutil_license() and avcodec_license(); the engine also links avformat and
        // swresample, so each library's own licence call is read and checked.
        val licenses = NativeBuildInfo.ffmpeg()!!.libraryLicenses
        assertThat(licenses.keys).containsExactly("avutil", "avcodec", "avformat", "swresample")
        assertThat(licenses["avutil"]).isEqualTo("LGPL version 2.1 or later")
        assertThat(licenses["avcodec"]).isEqualTo("LGPL version 2.1 or later")
        assertThat(licenses["avformat"]).isEqualTo("LGPL version 2.1 or later")
        assertThat(licenses["swresample"]).isEqualTo("LGPL version 2.1 or later")
    }

    @Test
    fun fastAndBalancedResamplingRunTheSoxrSimdEngine() {
        // R2-17: Fast (soxr LQ) and Balanced (soxr HQ, 20-bit; R8.6-08, BN-267) must use cr32s (NEON on ARM, SSE on x86_64).
        assertThat(NativeBuildInfo.soxrEngine(NativeBuildInfo.ResamplerQuality.FAST)).isEqualTo("cr32s")
        assertThat(NativeBuildInfo.soxrEngine(NativeBuildInfo.ResamplerQuality.BALANCED)).isEqualTo("cr32s")
    }

    @Test
    fun audiophileResamplingStaysOnTheDoublePrecisionEngine() {
        // A-076: VHQ is double precision by design (cr64, or cr64s where AVX exists).
        assertThat(NativeBuildInfo.soxrEngine(NativeBuildInfo.ResamplerQuality.AUDIOPHILE)).isIn(listOf("cr64", "cr64s"))
    }
}
