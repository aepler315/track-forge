package dev.trackforge.buildlogic.nativegates

import com.google.common.truth.Truth.assertThat
import dev.trackforge.buildlogic.nativegates.Fixtures.elf
import dev.trackforge.buildlogic.nativegates.Fixtures.goodAbi
import dev.trackforge.buildlogic.nativegates.Fixtures.lib
import org.junit.jupiter.api.Test

class RulesTest {
    private val allGood = Rules.SHIPPED_ABIS.flatMap { goodAbi(it) }

    // ---- 16 KB alignment -------------------------------------------------------------------

    @Test
    fun `16 KB alignment passes for 0x4000 and larger on 64-bit ABIs`() {
        val libs = listOf(
            lib("arm64-v8a", "a.so", elf(aligns = listOf(0x4000L, 0x10000L))),
            lib("x86_64", "b.so", elf(aligns = listOf(0x4000L))),
        )
        assertThat(Rules.pageAlignment(libs)).isEmpty()
    }

    @Test
    fun `16 KB alignment fails a 4 KB LOAD segment on a 64-bit ABI`() {
        val libs = listOf(lib("arm64-v8a", "libold.so", elf(aligns = listOf(0x4000L, 0x1000L))))
        assertThat(Rules.pageAlignment(libs)).containsExactly(
            "arm64-v8a/libold.so: PT_LOAD p_align 0x1000 < 0x4000 (16 KB pages, RB-08)",
        )
    }

    @Test
    fun `16 KB alignment does not apply to armeabi-v7a`() {
        val libs = listOf(lib("armeabi-v7a", "libffmpeg.so", elf(is64 = false, aligns = listOf(0x1000L))))
        assertThat(Rules.pageAlignment(libs)).isEmpty()
    }

    @Test
    fun `a library with no LOAD segments fails alignment`() {
        assertThat(Rules.pageAlignment(listOf(lib("x86_64", "weird.so", elf(aligns = emptyList()))))).hasSize(1)
    }

    @Test
    fun `zip alignment requires stored 16 KB aligned native entries only`() {
        val entries = listOf(
            ZipLayout.Entry("lib/arm64-v8a/good.so", 0, 10, 10, 0x8000),
            ZipLayout.Entry("lib/arm64-v8a/deflated.so", 8, 5, 10, 0x10000),
            ZipLayout.Entry("lib/arm64-v8a/misaligned.so", 0, 10, 10, 0x4004),
            ZipLayout.Entry("classes.dex", 8, 5, 10, 3),
        )
        val v = Rules.zipAlignment("app.apk", entries)
        assertThat(v).hasSize(2)
        assertThat(v[0]).contains("deflated.so: compressed")
        assertThat(v[1]).contains("misaligned.so: data offset 16388 is not 16 KB aligned")
    }

    // ---- packaging -------------------------------------------------------------------------

    @Test
    fun `stripped rule fails a library with debug info`() {
        val libs = listOf(lib("arm64-v8a", "a.so", elf(sections = listOf(".text", ".debug_info"))), lib("arm64-v8a", "b.so"))
        assertThat(Rules.stripped(libs)).containsExactly(
            "arm64-v8a/a.so: contains .debug_info; release libraries must be stripped (RB-06)",
        )
    }

    @Test
    fun `build ID rule honours the exemption list`() {
        val libs = listOf(
            lib("arm64-v8a", "libffmpeg.so", elf(buildId = null)),
            lib("arm64-v8a", "libnew.so", elf(buildId = null)),
            lib("arm64-v8a", "libok.so"),
        )
        assertThat(Rules.buildIds(libs, setOf("libffmpeg.so"))).containsExactly("arm64-v8a/libnew.so: no GNU build ID (RB-06)")
    }

    @Test
    fun `exactly one libc++_shared per ABI and no other C++ runtime`() {
        assertThat(Rules.singleLibcxx(goodAbi("arm64-v8a"))).isEmpty()
        val missing = goodAbi("x86_64").filterNot { it.name == Rules.LIBCXX }
        assertThat(Rules.singleLibcxx(missing)).containsExactly("x86_64: 0 copies of libc++_shared.so, exactly one is required (RB-09)")
        val extra = goodAbi("x86_64") + lib("x86_64", "libgnustl_shared.so")
        assertThat(Rules.singleLibcxx(extra)).containsExactly("x86_64: ships libgnustl_shared.so; only libc++_shared.so is allowed (RB-09)")
    }

    @Test
    fun `x86 is not a release ABI`() {
        assertThat(Rules.shippedAbis(allGood)).isEmpty()
        assertThat(Rules.shippedAbis(goodAbi("x86"))).containsExactly(
            "lib/x86: ABI is not a release ABI (R1-05 ships arm64-v8a, armeabi-v7a, x86_64)",
        )
    }

    // ---- soxr SIMD -----------------------------------------------------------------------

    @Test
    fun `soxr passes with cr32s and without scalar cr32`() {
        assertThat(Rules.soxrSimd(allGood)).isEmpty()
    }

    @Test
    fun `soxr built scalar-only fails`() {
        // What arm64-v8a shipped before BN-190: FindSIMD32 did not match aarch64.
        val scalar = listOf(lib("arm64-v8a", Rules.SOXR, strings = setOf("cr32", "cr64", "vr32")))
        assertThat(Rules.soxrSimd(scalar)).containsExactly(
            "arm64-v8a/libsoxr.so: SIMD engine cr32s is not built in (RB-10)",
            "arm64-v8a/libsoxr.so: scalar engine cr32 is built in, so soxr may pick it at runtime (BN-190)",
        )
    }

    @Test
    fun `soxr with both engines fails because runtime selection can pick scalar`() {
        // What armeabi-v7a shipped before BN-190: cpu_has_simd32() is false on ARM without libavutil.
        val both = listOf(lib("armeabi-v7a", Rules.SOXR, strings = setOf("cr32", "cr32s", "cr64")))
        assertThat(Rules.soxrSimd(both)).containsExactly(
            "armeabi-v7a/libsoxr.so: scalar engine cr32 is built in, so soxr may pick it at runtime (BN-190)",
        )
    }

    @Test
    fun `soxr build record must assert WITH_CR32S=1 and WITH_CR32=0`() {
        assertThat(Rules.soxrBuildRecord("arm64-v8a", "# c\nWITH_CR32S=1\nWITH_CR32=0\n")).isEmpty()
        assertThat(Rules.soxrBuildRecord("arm64-v8a", "WITH_CR32S=0\nWITH_CR32=1\n")).hasSize(2)
        assertThat(Rules.soxrBuildRecord("x86_64", null)).hasSize(1)
    }

    // ---- size budgets ----------------------------------------------------------------------

    @Test
    fun `size budgets pass under and fail over the plan limits`() {
        val libs = listOf(lib("arm64-v8a", "a.so", size = 5_470_000), lib("arm64-v8a", "b.so", size = 100_000))
        assertThat(Rules.sizeBudgets("app-arm64-v8a-release.apk", 10_150_000, libs, Rules.PLAN_BUDGETS)).isEmpty()

        val big = listOf(lib("arm64-v8a", "a.so", size = 8_000_001))
        val v = Rules.sizeBudgets("app-arm64-v8a-release.apk", 20_000_001, big, Rules.PLAN_BUDGETS)
        assertThat(v).containsExactly(
            "app-arm64-v8a-release.apk: 20.00 MB exceeds the arm64-v8a APK budget of 20.00 MB (R21.1-11)",
            "arm64-v8a stripped native libraries total 8.00 MB, over the 8.00 MB budget (R21.1-11)",
        )
    }

    @Test
    fun `size budgets are configurable`() {
        val v = Rules.sizeBudgets("x.apk", 2_000, listOf(lib("arm64-v8a", "a.so", size = 2_000)), Rules.Budgets(1_000, 1_000))
        assertThat(v).hasSize(2)
    }

    // ---- linkage ---------------------------------------------------------------------------

    @Test
    fun `clean linkage passes`() {
        assertThat(Rules.linkage(allGood)).isEmpty()
    }

    @Test
    fun `engine that loads TagLib or lacks FFmpeg and soxr NEEDED entries fails`() {
        val bad = goodAbi("arm64-v8a").map {
            if (it.name == Rules.ENGINE) it.copy(elf = elf(needed = listOf(Rules.TAGLIB))) else it
        }
        assertThat(Rules.linkage(bad)).containsExactly(
            "arm64-v8a/libtrackforge_engine.so: no DT_NEEDED libffmpeg.so (FFmpeg must stay a separate .so)",
            "arm64-v8a/libtrackforge_engine.so: no DT_NEEDED libsoxr.so (soxr must stay a separate .so)",
            "arm64-v8a/libtrackforge_engine.so: DT_NEEDED libtag.so; only libtrackforge_tags.so may load TagLib",
        )
    }

    @Test
    fun `tag reader without libtag NEEDED, or TagLib linked in statically, fails`() {
        val bad = goodAbi("x86_64").map {
            if (it.name == Rules.TAGS) {
                it.copy(elf = elf(needed = listOf(Rules.LIBCXX)), definedDynamicSymbols = setOf("_ZN6TagLib7FileRefC1EPKcbNS_15AudioPropertiesE", "Java_x"))
            } else {
                it
            }
        }
        val v = Rules.linkage(bad)
        assertThat(v).hasSize(2)
        assertThat(v[0]).isEqualTo("x86_64/libtrackforge_tags.so: no DT_NEEDED libtag.so (TagLib must stay a separate .so)")
        assertThat(v[1]).startsWith("x86_64/libtrackforge_tags.so: defines 1 third-party LGPL symbols")
    }

    @Test
    fun `engine carrying FFmpeg code statically fails`() {
        val bad = goodAbi("arm64-v8a").map {
            if (it.name == Rules.ENGINE) it.copy(definedDynamicSymbols = setOf("avcodec_open2", "soxr_create"), strings = setOf("libavutil license: LGPL version 2.1 or later")) else it
        }
        val v = Rules.linkage(bad)
        assertThat(v).hasSize(2)
        assertThat(v[1]).contains("contains FFmpeg's licence string")
    }

    @Test
    fun `missing engine is reported`() {
        assertThat(Rules.linkage(goodAbi("arm64-v8a").filterNot { it.name == Rules.ENGINE })).containsExactly("arm64-v8a: libtrackforge_engine.so missing")
    }

    // ---- FFmpeg licence --------------------------------------------------------------------

    @Test
    fun `LGPL FFmpeg passes`() {
        assertThat(Rules.ffmpegLicence("arm64-v8a", setOf("libavutil license: LGPL version 2.1 or later", Fixtures.GOOD_CONFIGURE))).isEmpty()
    }

    @Test
    fun `GPL or nonfree FFmpeg fails`() {
        val gpl = setOf(
            "libavutil license: GPL version 2 or later",
            "--target-os=android --enable-gpl --enable-version3 --enable-nonfree --disable-everything",
        )
        assertThat(Rules.ffmpegLicence("x86_64", gpl)).containsExactly(
            "x86_64/libffmpeg.so: licence is \"GPL version 2 or later\", must be \"LGPL version 2.1 or later\" (CONFIG_GPL/NONFREE/VERSION3 not all 0)",
            "x86_64/libffmpeg.so: configured with --enable-gpl (RB-01 forbids it)",
            "x86_64/libffmpeg.so: configured with --enable-nonfree (RB-01 forbids it)",
            "x86_64/libffmpeg.so: configured with --enable-version3 (RB-01 forbids it)",
            "x86_64/libffmpeg.so: configure line lacks --disable-gpl (RB-01)",
            "x86_64/libffmpeg.so: configure line lacks --disable-nonfree (RB-01)",
        )
    }

    @Test
    fun `FFmpeg without embedded licence or configure strings fails`() {
        assertThat(Rules.ffmpegLicence("arm64-v8a", emptySet())).hasSize(2)
    }

    @Test
    fun `FFmpeg configure line with a host-absolute path fails (BN-250)`() {
        val leaky = "--prefix=/mnt/c/Users/someone/ffmpeg/.build/arm64-v8a/install --target-os=android " +
            "--cc=/mnt/c/Users/someone/ndk/bin/aarch64-linux-android26-clang --disable-gpl --disable-nonfree"
        assertThat(Rules.ffmpegLicence("arm64-v8a", setOf("libavutil license: LGPL version 2.1 or later", leaky))).containsExactly(
            "arm64-v8a/libffmpeg.so: configure line carries 2 host-absolute path(s), e.g. " +
                "/mnt/c/Users/someone/ffmpeg/.build/arm64-v8a/install, /mnt/c/Users/someone/ndk/bin/aarch64-linux-android26-clang; " +
                "the licence screen shows this line (BN-250)",
        )
    }

    @Test
    fun `host path detection covers POSIX, Windows, quoted and -I values but not bare names`() {
        assertThat(Rules.configureHostPaths(Fixtures.GOOD_CONFIGURE)).isEmpty()
        assertThat(Rules.configureHostPaths("--target-os=android --enable-protocol='file,fd,pipe' --extra-ldflags= --extra-libs=-lm")).isEmpty()
        assertThat(Rules.configureHostPaths("--sysroot=C:/Android/ndk/sysroot")).containsExactly("C:/Android/ndk/sysroot")
        assertThat(Rules.configureHostPaths("--cc=D:\\ndk\\clang.exe")).containsExactly("D:\\ndk\\clang.exe")
        assertThat(Rules.configureHostPaths("--extra-cflags='-O3 -I/home/me/include'")).containsExactly("-I/home/me/include")
        assertThat(Rules.configureHostPaths("--prefix='/opt/x'")).containsExactly("/opt/x")
    }

    @Test
    fun `configure line is the longest --target-os string`() {
        assertThat(Rules.ffmpegConfigureLine(setOf("--target-os=x", Fixtures.GOOD_CONFIGURE, "unrelated"))).isEqualTo(Fixtures.GOOD_CONFIGURE)
    }

    // ---- inventory -------------------------------------------------------------------------

    private val inventory = Inventory.parse(
        """
        {"schema": 1, "components": [
          {"id": "ffmpeg", "name": "FFmpeg", "kind": "native", "license": "LGPL-2.1-or-later", "licenseText": "t/lgpl.txt", "soFiles": ["libffmpeg.so"], "vendoredDir": "ffmpeg"},
          {"id": "androidx", "name": "AndroidX", "kind": "jvm", "license": "Apache-2.0", "licenseText": "t/apache.txt", "maven": ["androidx.*"]},
          {"id": "kotlinx", "name": "kotlinx", "kind": "jvm", "license": "Apache-2.0", "licenseText": "t/apache.txt", "maven": ["org.jetbrains.kotlinx:kotlinx-coroutines-*"]},
          {"id": "own", "name": "Own", "kind": "first-party", "license": "Proprietary", "soFiles": ["libtrackforge_engine.so"]}
        ]}
        """.trimIndent(),
    )

    @Test
    fun `every packaged library needs an inventory entry`() {
        val libs = listOf(lib("arm64-v8a", "libffmpeg.so"), lib("arm64-v8a", "libtrackforge_engine.so"), lib("x86_64", "libmystery.so"))
        assertThat(Rules.inventoryCoversLibs(libs, inventory)).containsExactly(
            "libmystery.so is packaged but has no third-party inventory entry (R2-10, R19.16-02)",
        )
    }

    @Test
    fun `every vendored third_party directory needs an inventory entry`() {
        assertThat(Rules.inventoryCoversVendored(listOf("ffmpeg", "newlib"), inventory)).containsExactly(
            "third_party/newlib is vendored but has no inventory entry (R2-10)",
        )
    }

    @Test
    fun `maven globs match group and module`() {
        val modules = listOf(
            Rules.MavenModule("androidx.core", "core", "1.15.0"),
            Rules.MavenModule("org.jetbrains.kotlinx", "kotlinx-coroutines-core", "1.9.0"),
            Rules.MavenModule("org.jetbrains.kotlinx", "kotlinx-serialization-core", "1.7.3"),
            Rules.MavenModule("com.example", "lib", "1"),
        )
        assertThat(Rules.inventoryCoversMaven(modules, inventory)).containsExactly(
            "org.jetbrains.kotlinx:kotlinx-serialization-core:1.7.3 is on the runtime classpath but has no inventory entry (R2-10)",
            "com.example:lib:1 is on the runtime classpath but has no inventory entry (R2-10)",
        )
    }

    @Test
    fun `inventory structure rules`() {
        val bad = Inventory.parse(
            """
            {"schema": 1, "components": [
              {"id": "a", "name": "A", "kind": "jvm", "license": "LGPL-2.1", "licenseText": "ok.txt"},
              {"id": "b", "name": "B", "kind": "native", "license": "GPL-2.0-only", "licenseText": "missing.txt"},
              {"id": "c", "name": "C", "kind": "native", "license": "MIT"},
              {"id": "c", "name": "C2", "kind": "plugin", "license": "MIT", "licenseText": "ok.txt"}
            ]}
            """.trimIndent(),
        )
        val v = Rules.inventoryWellFormed(bad) { it == "ok.txt" }
        assertThat(v).containsExactly(
            "inventory: duplicate id c",
            "inventory: a is LGPL-2.1 on the JVM classpath; LGPL ships only as separate .so files (R2-08)",
            "inventory: b licenseText missing.txt does not exist or is empty",
            "inventory: b is GPL-2.0-only; GPL components are not allowed (R2-07, R2-08)",
            "inventory: c has no licenseText (the in-app screen must show the full text, R2-10)",
            "inventory: c has unknown kind plugin",
        )
        assertThat(Rules.inventoryWellFormed(inventory) { true }).isEmpty()
    }

    // ---- POM licences ----------------------------------------------------------------------

    @Test
    fun `GPL family detection`() {
        assertThat(Rules.isGpl("GNU General Public License, version 2")).isTrue()
        assertThat(Rules.isGpl("GPL-3.0-only")).isTrue()
        assertThat(Rules.isGpl("AGPL-3.0")).isTrue()
        assertThat(Rules.isGpl("GNU Lesser General Public License")).isFalse()
        assertThat(Rules.isGpl("GPL2 w/ CPE (GPL with Classpath exception)")).isFalse()
        assertThat(Rules.isGpl("The Apache Software License, Version 2.0")).isFalse()
        assertThat(Rules.isGpl("Eclipse Public License")).isFalse()
        assertThat(Rules.isLgpl("LGPL-2.1-or-later")).isTrue()
    }

    @Test
    fun `POM licence report fails GPL and LGPL artifacts`() {
        val m = { n: String -> Rules.MavenModule("g", n, "1") }
        val v = Rules.pomLicences(
            mapOf(
                m("ok") to listOf("The Apache Software License, Version 2.0"),
                m("gpl") to listOf("GNU General Public License v3.0"),
                m("lgpl") to listOf("GNU Lesser General Public License"),
                m("unknown") to emptyList(),
            ),
        )
        assertThat(v).hasSize(2)
        assertThat(v[0]).startsWith("g:gpl:1 declares licence")
        assertThat(v[1]).startsWith("g:lgpl:1 declares licence")
    }

    @Test
    fun `POM licence names are read from license blocks`() {
        val pom = """
            <project><licenses>
              <license>
                <!-- comment -->
                <name>The Apache Software License, Version 2.0</name>
                <url>https://www.apache.org/licenses/LICENSE-2.0.txt</url>
              </license>
              <license><name>MIT</name></license>
            </licenses><name>not a licence</name></project>
        """.trimIndent()
        assertThat(Rules.pomLicenceNames(pom)).containsExactly("The Apache Software License, Version 2.0", "MIT").inOrder()
    }
}
