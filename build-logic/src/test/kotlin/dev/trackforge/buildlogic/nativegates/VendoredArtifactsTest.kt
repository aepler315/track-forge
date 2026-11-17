package dev.trackforge.buildlogic.nativegates

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runs the rules over the real checked-in artifacts: the vendored prebuilts (with the pinned NDK's
 * llvm-readelf when it is installed) and the real third-party inventory with its licence texts.
 */
class VendoredArtifactsTest {
    private val repo = File(System.getProperty("trackforge.repoRoot") ?: "..").absoluteFile
    private val thirdParty = File(repo, "engine/audio/src/main/cpp/third_party")
    private val licences = File(repo, "feature/settings/src/main/assets/licenses")
    private val abis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")

    private fun readelf(): File? {
        val sdk = System.getProperty("trackforge.sdkDir").orEmpty()
        if (sdk.isBlank()) return null
        val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
        val host = when {
            windows -> "windows-x86_64"
            System.getProperty("os.name").startsWith("Mac", ignoreCase = true) -> "darwin-x86_64"
            else -> "linux-x86_64"
        }
        return File(sdk, "ndk/28.2.13676358/toolchains/llvm/prebuilt/$host/bin/llvm-readelf" + if (windows) ".exe" else "")
            .takeIf { it.isFile }
    }

    private fun elf(tool: File, so: File): ElfReport {
        val p = ProcessBuilder(listOf(tool.path) + ElfReport.READELF_ARGS + so.path).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(60, TimeUnit.SECONDS)
        return ElfReport.parse(out)
    }

    @Test
    fun `vendored FFmpeg is LGPL-only on every ABI`() {
        for (abi in abis) {
            val strings = printableStrings(File(thirdParty, "ffmpeg/prebuilts/$abi/libffmpeg.so").readBytes())
            assertThat(Rules.ffmpegLicence(abi, strings)).isEmpty()
            assertThat(Rules.ffmpegConfigureLine(strings)).contains("--disable-gpl")
        }
    }

    @Test
    fun `vendored soxr has only the SIMD single-precision engine and a matching build record`() {
        for (abi in abis) {
            val dir = File(thirdParty, "soxr/prebuilts/$abi")
            val lib = PackagedLib(abi, Rules.SOXR, ElfReport(true, emptyList(), emptyList(), emptyList(), null, null), 0, strings = printableStrings(File(dir, "libsoxr.so").readBytes()))
            assertThat(Rules.soxrSimd(listOf(lib))).isEmpty()
            assertThat(Rules.soxrBuildRecord(abi, File(dir, "SOXR_BUILD.txt").readText())).isEmpty()
        }
    }

    @Test
    fun `no x86 prebuilts are vendored`() {
        // Binaries only: a stale, gitignored include/ or LICENSE_REPORT.txt left by an old local
        // x86 build is not vendored and must not fail a developer checkout.
        for (lib in listOf("ffmpeg", "soxr", "taglib")) {
            val x86 = File(thirdParty, "$lib/prebuilts/x86")
            val libs = x86.walkTopDown().filter { it.isFile && (it.name.endsWith(".so") || it.name.endsWith(".a")) }.toList()
            assertThat(libs).isEmpty()
        }
    }

    @Test
    fun `vendored 64-bit prebuilts are 16 KB aligned and the 4 KB armeabi-v7a FFmpeg would fail`() {
        val tool = readelf()
        assumeTrue(tool != null, "NDK 28.2.13676358 llvm-readelf not installed")
        val libs = abis.filter { it in Rules.ABIS_64_BIT }.flatMap { abi ->
            listOf("ffmpeg/prebuilts/$abi/libffmpeg.so", "soxr/prebuilts/$abi/libsoxr.so", "taglib/prebuilts/$abi/libtag.so").map {
                val f = File(thirdParty, it)
                PackagedLib(abi, f.name, elf(tool!!, f), f.length())
            }
        }
        assertThat(Rules.pageAlignment(libs)).isEmpty()
        assertThat(libs.filter { it.name == Rules.SOXR }.map { it.elf.buildId }).doesNotContain(null)

        // Negative control: the real armeabi-v7a libffmpeg.so has 4 KB LOAD segments; were it a
        // 64-bit library the gate must reject it.
        val v7 = elf(tool!!, File(thirdParty, "ffmpeg/prebuilts/armeabi-v7a/libffmpeg.so"))
        assertThat(v7.loadAlignments).contains(0x1000L)
        assertThat(Rules.pageAlignment(listOf(PackagedLib("arm64-v8a", Rules.FFMPEG, v7, 0)))).isNotEmpty()
    }

    @Test
    fun `the real inventory is well formed and covers every vendored library`() {
        val inventory = Inventory.parse(File(licences, "inventory.json").readText())
        assertThat(Rules.inventoryWellFormed(inventory) { File(licences, it).let { f -> f.isFile && f.readText().isNotBlank() } }).isEmpty()
        val vendored = thirdParty.listFiles()!!.filter { it.isDirectory && !it.name.startsWith(".") }.map { it.name }
        assertThat(vendored).containsAtLeast("ffmpeg", "soxr", "taglib", "signalsmith-stretch")
        assertThat(Rules.inventoryCoversVendored(vendored, inventory)).isEmpty()
        for (so in listOf("libffmpeg.so", "libsoxr.so", "libtag.so", "liboboe.so", "libc++_shared.so", "libtrackforge_engine.so", "libtrackforge_tags.so", "libandroidx.graphics.path.so")) {
            assertThat(inventory.forSo(so)).isNotNull()
        }
        assertThat(inventory.forMaven("androidx.media3", "media3-session")?.id).isEqualTo("media3")
        assertThat(inventory.forMaven("androidx.compose.ui", "ui")?.id).isEqualTo("compose")
        assertThat(inventory.forMaven("androidx.core", "core-ktx")?.id).isEqualTo("androidx")
        assertThat(inventory.forMaven("org.jetbrains.kotlin", "kotlin-stdlib")?.id).isEqualTo("kotlin")
        assertThat(inventory.forMaven("com.google.oboe", "oboe")?.id).isEqualTo("oboe")
    }
}
