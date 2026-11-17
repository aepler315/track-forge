package dev.trackforge.player.feature.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.File

class LicenseInventoryTest {
    // Gradle runs module unit tests with the module directory as the working directory.
    private val assets = File("src/main/assets")
    private val entries = LicenseInventory.parse(File(assets, LicenseInventory.INVENTORY_ASSET).readText())
    private val shown = LicenseInventory.displayed(entries)

    @Test
    fun `the notices screen lists every vendored native component and the JVM stacks`() {
        assertThat(shown.map { it.id }).containsAtLeast(
            "ffmpeg", "soxr", "pffft", "taglib", "utfcpp", "signalsmith-stretch", "signalsmith-linear", "oboe", "libcxx",
            "androidx", "compose", "media3", "room", "kotlin", "kotlinx-coroutines", "kotlinx-serialization", "dagger-hilt",
        )
    }

    @Test
    fun `first-party code is not listed as a notice`() {
        assertThat(entries.map { it.id }).contains("trackforge")
        assertThat(shown.map { it.id }).doesNotContain("trackforge")
    }

    @Test
    fun `native components come first, alphabetical within each group`() {
        val kinds = shown.map { it.kind }
        assertThat(kinds.indexOfLast { it == "native" }).isLessThan(kinds.indexOfFirst { it == "jvm" })
        val natives = shown.filter { it.kind == "native" }.map { it.name.lowercase() }
        assertThat(natives).isInOrder()
    }

    @Test
    fun `every listed component opens a non-empty full licence text`() {
        for (entry in shown) {
            assertThat(entry.licenseText).isNotNull()
            val text = File(assets, "${LicenseInventory.ASSET_DIR}/${entry.licenseText}")
            assertThat(text.isFile).isTrue()
            assertThat(text.readText().length).isGreaterThan(500)
        }
        assertThat(LicenseInventory.licenseTextPaths(entries)).contains("licenses/texts/LGPL-2.1.txt")
    }

    @Test
    fun `LGPL components carry the full LGPL text`() {
        for (id in listOf("ffmpeg", "soxr", "taglib")) {
            val entry = shown.single { it.id == id }
            val text = File(assets, "${LicenseInventory.ASSET_DIR}/${entry.licenseText}").readText()
            assertThat(text).contains("GNU LESSER GENERAL PUBLIC LICENSE")
            assertThat(text).contains("Version 2.1, February 1999")
        }
    }

    @Test
    fun `parse rejects a wrong schema and incomplete components`() {
        assertThrows(IllegalArgumentException::class.java) { LicenseInventory.parse("""{"schema": 2, "components": []}""") }
        assertThrows(IllegalStateException::class.java) {
            LicenseInventory.parse("""{"schema": 1, "components": [{"id": "x", "kind": "jvm", "license": "MIT"}]}""")
        }
    }

    @Test
    fun `FFmpeg notice carries the LGPL statement, the runtime licence and the exact configure line`() {
        val text = FfmpegNotice.text("LGPL version 2.1 or later", "--target-os=android --disable-gpl --disable-nonfree", "7.1.1")
        assertThat(text).startsWith(FfmpegNotice.STATEMENT)
        assertThat(text).contains("LGPLv2.1")
        assertThat(text).contains("Licence reported by the loaded library: LGPL version 2.1 or later")
        assertThat(text).contains("Configure line of this build:\n--target-os=android --disable-gpl --disable-nonfree")
        assertThat(text).contains("Version: 7.1.1")
    }

    @Test
    fun `FFmpeg notice shows the vendored builds' full configure flags and no build-machine path (BN-250)`() {
        val prebuilts = File("../../engine/audio/src/main/cpp/third_party/ffmpeg/prebuilts")
        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86_64")) {
            val configure = File(prebuilts, "$abi/FFMPEG_BUILD.txt").readLines()
                .single { it.startsWith("configure=") }.removePrefix("configure=")
            val text = FfmpegNotice.text("LGPL version 2.1 or later", configure, "7.1.1")
            assertThat(text).contains("Configure line of this build:\n$configure\n")
            assertThat(text).contains("--disable-gpl")
            assertThat(text).contains("--disable-nonfree")
            assertThat(text).contains("--enable-decoder='flac,alac,mp3")
            assertThat(text).contains("--cc=")
            for (hostPath in listOf("/mnt/", "/home/", "/Users/", "C:/", "--prefix=", "--sysroot=")) {
                assertThat(text).doesNotContain(hostPath)
            }
        }
    }

    @Test
    fun `FFmpeg notice says so when the library is not loaded`() {
        val text = FfmpegNotice.text(null, null, null)
        assertThat(text).contains("not available (FFmpeg is not loaded on this device)")
        assertThat(text).doesNotContain("Version:")
    }
}
