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
    fun `vendored prebuilts are 16 KB aligned, stripped and all carry a GNU build ID`() {
        val tool = readelf()
        assumeTrue(tool != null, "NDK 28.2.13676358 llvm-readelf not installed")
        val libs = abis.flatMap { abi ->
            listOf("ffmpeg/prebuilts/$abi/libffmpeg.so", "soxr/prebuilts/$abi/libsoxr.so", "taglib/prebuilts/$abi/libtag.so").map {
                val f = File(thirdParty, it)
                Triple(PackagedLib(abi, f.name, elf(tool!!, f), f.length()), f, abi)
            }
        }
        assertThat(Rules.pageAlignment(libs.map { it.first })).isEmpty()
        // BN-250: since the FFmpeg/TagLib rebuild every ABI, armeabi-v7a included, links 16 KB pages.
        for ((lib, _, _) in libs) assertThat(lib.elf.loadAlignments.distinct()).containsExactly(Rules.PAGE_16K)
        // BN-250 emptied nativeGates.buildIdExempt: no vendored library may lack a build ID, and the
        // NDK-free reader used by the symbols archive agrees with llvm-readelf.
        assertThat(Rules.buildIds(libs.map { it.first }, exempt = emptySet())).isEmpty()
        for ((lib, file, _) in libs) assertThat(ElfBuildId.read(file.readBytes())).isEqualTo(lib.elf.buildId)
        assertThat(Rules.stripped(libs.map { it.first })).isEmpty()

        // Negative control: a 4 KB LOAD segment on a 64-bit ABI must be rejected.
        val fourK = ElfReport(true, listOf(0x1000L, 0x1000L), emptyList(), emptyList(), null, null)
        assertThat(Rules.pageAlignment(listOf(PackagedLib("arm64-v8a", Rules.FFMPEG, fourK, 0)))).isNotEmpty()
    }

    private fun record(file: File): Map<String, String> = file.readLines().filter { '=' in it && !it.startsWith("#") }
        .associate { it.substringBefore('=') to it.substringAfter('=') }

    private val hostPathMarkers = listOf("/mnt/", "/home/", "/Users/", "C:/", "C:\\", "midi-music")

    @Test
    fun `FFmpeg build records match the shipped libraries and carry no host path (BN-250)`() {
        for (abi in abis) {
            val dir = File(thirdParty, "ffmpeg/prebuilts/$abi")
            val bytes = File(dir, "libffmpeg.so").readBytes()
            val strings = printableStrings(bytes)
            val rec = record(File(dir, "FFMPEG_BUILD.txt"))
            // The record's configure= is the line avutil_configuration() returns from this library.
            assertThat(rec["configure"]).isEqualTo(Rules.ffmpegConfigureLine(strings))
            assertThat(Rules.configureHostPaths(rec.getValue("configure"))).isEmpty()
            assertThat(rec["build_id"]).isEqualTo(ElfBuildId.read(bytes))
            assertThat(rec["abi"]).isEqualTo(abi)
            assertThat(rec["ndk"]).isEqualTo("28.2.13676358")
            assertThat(rec["license"]).isEqualTo(Rules.FFMPEG_LGPL)
            // No build-machine path anywhere in the shipped bytes (configure line, __FILE__, ...).
            assertThat(strings.filter { s -> hostPathMarkers.any { it in s } }).isEmpty()
        }
    }

    @Test
    fun `TagLib build records match the shipped libraries (BN-250)`() {
        for (abi in abis) {
            val dir = File(thirdParty, "taglib/prebuilts/$abi")
            val bytes = File(dir, "libtag.so").readBytes()
            val rec = record(File(dir, "TAGLIB_BUILD.txt"))
            assertThat(rec["build_id"]).isEqualTo(ElfBuildId.read(bytes))
            assertThat(rec["abi"]).isEqualTo(abi)
            assertThat(rec["ldflags"]).contains("--build-id=sha1")
            assertThat(printableStrings(bytes).filter { s -> hostPathMarkers.any { it in s } }).isEmpty()
        }
    }

    @Test
    fun `unstripped symbol copies, where present, match the vendored build IDs (BN-250)`() {
        val entries = listOf("ffmpeg" to Rules.FFMPEG, "taglib" to Rules.TAGLIB).flatMap { (dir, so) ->
            abis.map { abi ->
                val unstripped = File(thirdParty, "$dir/symbols/$abi/$so")
                PrebuiltSymbols.Entry(
                    abi,
                    so,
                    ElfBuildId.read(File(thirdParty, "$dir/prebuilts/$abi/$so").readBytes()),
                    unstripped.takeIf { it.isFile }?.let { ElfBuildId.read(it.readBytes()) },
                    unstripped.isFile,
                )
            }
        }
        // Every vendored library has a build ID even where no unstripped copy exists (CI).
        assertThat(entries.map { it.strippedId }).doesNotContain(null)
        val present = entries.filter { it.unstrippedPresent }
        assumeTrue(present.isNotEmpty(), "no unstripped copies in this checkout (they are git-ignored)")
        assertThat(PrebuiltSymbols.verify(present)).isEmpty()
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
