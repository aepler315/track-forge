package dev.trackforge.buildlogic.nativegates

/**
 * The M1 native packaging, 16 KB alignment, size budget and licence rules (§2 [R2-08]..[R2-17],
 * §21.1 [R21.1-11], §21.3 [R21.3-48], [R21.3-49], Appendix B.2/B.3; BN-193..BN-196).
 *
 * Every rule is a pure function that returns human-readable violations; an empty list passes.
 */
object Rules {
    val SHIPPED_ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86_64")
    val ABIS_64_BIT = setOf("arm64-v8a", "x86_64")
    const val PAGE_16K = 0x4000L
    const val ENGINE = "libtrackforge_engine.so"
    const val TAGS = "libtrackforge_tags.so"
    const val FFMPEG = "libffmpeg.so"
    const val SOXR = "libsoxr.so"
    const val TAGLIB = "libtag.so"
    const val LIBCXX = "libc++_shared.so"

    // ---- R21.3-49 / RB-08: 16 KB pages -------------------------------------------------------

    /** Every PT_LOAD of every `.so` on a 64-bit ABI has p_align >= 16 KB. */
    fun pageAlignment(libs: List<PackagedLib>): List<String> = libs
        .filter { it.abi in ABIS_64_BIT }
        .flatMap { lib ->
            if (lib.elf.loadAlignments.isEmpty()) {
                listOf("${lib.abi}/${lib.name}: no PT_LOAD program headers")
            } else {
                lib.elf.loadAlignments.filter { it < PAGE_16K }.distinct().map { align ->
                    "${lib.abi}/${lib.name}: PT_LOAD p_align 0x${align.toString(16)} < 0x4000 (16 KB pages, RB-08)"
                }
            }
        }

    /** `zipalign -c -P 16` for native code: every `.so` STORED and starting on a 16 KB boundary. */
    fun zipAlignment(apkName: String, entries: List<ZipLayout.Entry>): List<String> = entries
        .filter { it.name.startsWith("lib/") && it.name.endsWith(".so") }
        .flatMap { e ->
            buildList {
                if (e.method != 0) add("$apkName!${e.name}: compressed (method ${e.method}); must be STORED for mmap")
                if (e.dataOffset % PAGE_16K != 0L) add("$apkName!${e.name}: data offset ${e.dataOffset} is not 16 KB aligned")
            }
        }

    // ---- R21.3-49 / RB-06 / RB-09: stripping, build IDs, one libc++ ------------------------

    fun stripped(libs: List<PackagedLib>): List<String> = libs.filter { it.elf.hasDebugInfo }
        .map { "${it.abi}/${it.name}: contains .debug_info; release libraries must be stripped (RB-06)" }

    fun buildIds(libs: List<PackagedLib>, exempt: Set<String>): List<String> = libs
        .filter { it.elf.buildId == null && it.name !in exempt }
        .map { "${it.abi}/${it.name}: no GNU build ID (RB-06)" }

    private val OTHER_STLS = setOf("libc++.so", "libgnustl_shared.so", "libstlport_shared.so", "libc++_static.so")

    /** Per ABI of one APK: exactly one `libc++_shared.so` and no other C++ runtime. */
    fun singleLibcxx(libs: List<PackagedLib>): List<String> = libs.groupBy { it.abi }.flatMap { (abi, inAbi) ->
        buildList {
            val count = inAbi.count { it.name == LIBCXX }
            if (count != 1) add("$abi: $count copies of $LIBCXX, exactly one is required (RB-09)")
            inAbi.filter { it.name in OTHER_STLS }.forEach { add("$abi: ships ${it.name}; only $LIBCXX is allowed (RB-09)") }
        }
    }

    fun shippedAbis(libs: List<PackagedLib>): List<String> =
        libs.map { it.abi }.distinct().filter { it !in SHIPPED_ABIS }
            .map { "lib/$it: ABI is not a release ABI (R1-05 ships ${SHIPPED_ABIS.sorted().joinToString()})" }

    // ---- R2-17 / RB-10: soxr SIMD engine --------------------------------------------------

    /**
     * soxr names its engines with string literals compiled in only when the engine is built.
     * `cr32s` (SIMD) must be present and the scalar single-precision `cr32` absent, otherwise
     * soxr can pick scalar at runtime (BN-013, BN-190).
     */
    fun soxrSimd(libs: List<PackagedLib>): List<String> = libs.filter { it.name == SOXR }.flatMap { lib ->
        buildList {
            if ("cr32s" !in lib.strings) add("${lib.abi}/$SOXR: SIMD engine cr32s is not built in (RB-10)")
            if ("cr32" in lib.strings) add("${lib.abi}/$SOXR: scalar engine cr32 is built in, so soxr may pick it at runtime (BN-190)")
        }
    }

    /** `prebuilts/<abi>/SOXR_BUILD.txt` written by build_android_lgpl.sh must assert WITH_CR32S=1 and WITH_CR32=0. */
    fun soxrBuildRecord(abi: String, record: String?): List<String> {
        if (record == null) return listOf("$abi: soxr prebuilts have no SOXR_BUILD.txt; rebuild with build_android_lgpl.sh (RB-10)")
        val props = record.lineSequence().filter { '=' in it && !it.startsWith("#") }
            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        return buildList {
            if (props["WITH_CR32S"] != "1") add("$abi: SOXR_BUILD.txt WITH_CR32S=${props["WITH_CR32S"]}, must be 1 (RB-10)")
            if (props["WITH_CR32"] != "0") add("$abi: SOXR_BUILD.txt WITH_CR32=${props["WITH_CR32"]}, must be 0 (BN-190)")
        }
    }

    // ---- R21.1-11 / R2.1-02: size budgets -------------------------------------------------

    data class Budgets(val maxArm64ApkBytes: Long, val maxArm64NativeBytes: Long)

    /** Decimal megabytes: the stricter reading of "8 MB" / "20 MB". */
    val PLAN_BUDGETS = Budgets(maxArm64ApkBytes = 20_000_000L, maxArm64NativeBytes = 8_000_000L)

    fun sizeBudgets(arm64ApkName: String, arm64ApkBytes: Long, arm64Libs: List<PackagedLib>, budgets: Budgets): List<String> {
        val native = arm64Libs.sumOf { it.uncompressedSize }
        return buildList {
            if (arm64ApkBytes > budgets.maxArm64ApkBytes) {
                add("$arm64ApkName: ${mb(arm64ApkBytes)} exceeds the arm64-v8a APK budget of ${mb(budgets.maxArm64ApkBytes)} (R21.1-11)")
            }
            if (native > budgets.maxArm64NativeBytes) {
                add("arm64-v8a stripped native libraries total ${mb(native)}, over the ${mb(budgets.maxArm64NativeBytes)} budget (R21.1-11)")
            }
        }
    }

    fun mb(bytes: Long): String = "%.2f MB".format(java.util.Locale.ROOT, bytes / 1_000_000.0)

    // ---- R21.3-48 / R2-08: linkage --------------------------------------------------------

    private val FOREIGN_SYMBOL = Regex("""^(_ZN6TagLib|_ZNK6TagLib|_ZTVN6TagLib|av_|avcodec_|avformat_|avutil_|swr_|soxr_)""")

    /**
     * LGPL libraries stay separate shared objects (§2 [R2-08], [RB-11] item 5):
     * - the engine has DT_NEEDED libffmpeg.so and libsoxr.so, and never libtag.so;
     * - the tag reader has DT_NEEDED libtag.so;
     * - no TrackForge library defines TagLib, FFmpeg or soxr symbols (they would be static copies).
     */
    fun linkage(libs: List<PackagedLib>): List<String> = libs.groupBy { it.abi }.flatMap { (abi, inAbi) ->
        val byName = inAbi.associateBy { it.name }
        buildList {
            val engine = byName[ENGINE]
            if (engine == null) {
                add("$abi: $ENGINE missing")
            } else {
                if (FFMPEG !in engine.elf.needed) add("$abi/$ENGINE: no DT_NEEDED $FFMPEG (FFmpeg must stay a separate .so)")
                if (SOXR !in engine.elf.needed) add("$abi/$ENGINE: no DT_NEEDED $SOXR (soxr must stay a separate .so)")
                if (TAGLIB in engine.elf.needed) add("$abi/$ENGINE: DT_NEEDED $TAGLIB; only $TAGS may load TagLib")
            }
            val tags = byName[TAGS]
            if (tags != null && TAGLIB !in tags.elf.needed) add("$abi/$TAGS: no DT_NEEDED $TAGLIB (TagLib must stay a separate .so)")
            if (tags != null && byName[TAGLIB] == null) add("$abi: $TAGS is packaged without $TAGLIB")
            for (own in listOfNotNull(engine, tags)) {
                val foreign = own.definedDynamicSymbols.filter { FOREIGN_SYMBOL.containsMatchIn(it) }.sorted()
                if (foreign.isNotEmpty()) {
                    add("$abi/${own.name}: defines ${foreign.size} third-party LGPL symbols (statically linked?), e.g. ${foreign.take(3).joinToString()}")
                }
                if (own.strings.any { it.startsWith(FFMPEG_LICENSE_PREFIX_MARKER) }) {
                    add("$abi/${own.name}: contains FFmpeg's licence string, so FFmpeg is linked into it statically")
                }
            }
        }
    }

    // ---- R21.3-48 / R2-07 / RB-01: FFmpeg LGPL-only ---------------------------------------

    const val FFMPEG_LGPL = "LGPL version 2.1 or later"
    private const val FFMPEG_LICENSE_PREFIX_MARKER = "libavutil license: "

    /**
     * FFmpeg's `avutil_license()` string is derived by configure from CONFIG_GPL, CONFIG_VERSION3
     * and CONFIG_NONFREE: it reads exactly "LGPL version 2.1 or later" only when all three are 0.
     * The embedded `avutil_configuration()` line must carry --disable-gpl --disable-nonfree and none
     * of --enable-gpl, --enable-nonfree, --enable-version3.
     */
    fun ffmpegLicence(abi: String, strings: Set<String>): List<String> {
        val licence = strings.firstOrNull { it.startsWith(FFMPEG_LICENSE_PREFIX_MARKER) }?.removePrefix(FFMPEG_LICENSE_PREFIX_MARKER)
        val configure = ffmpegConfigureLine(strings)
        return buildList {
            when (licence) {
                null -> add("$abi/$FFMPEG: no embedded licence string (avutil_license)")
                FFMPEG_LGPL -> Unit
                else -> add("$abi/$FFMPEG: licence is \"$licence\", must be \"$FFMPEG_LGPL\" (CONFIG_GPL/NONFREE/VERSION3 not all 0)")
            }
            if (configure == null) {
                add("$abi/$FFMPEG: no embedded configure line (avutil_configuration)")
            } else {
                val flags = configure.split(Regex("\\s+")).toSet()
                for (bad in listOf("--enable-gpl", "--enable-nonfree", "--enable-version3")) {
                    if (bad in flags) add("$abi/$FFMPEG: configured with $bad (RB-01 forbids it)")
                }
                for (needed in listOf("--disable-gpl", "--disable-nonfree")) {
                    if (needed !in flags) add("$abi/$FFMPEG: configure line lacks $needed (RB-01)")
                }
                val hostPaths = configureHostPaths(configure)
                if (hostPaths.isNotEmpty()) {
                    add(
                        "$abi/$FFMPEG: configure line carries ${hostPaths.size} host-absolute path(s), e.g. " +
                            "${hostPaths.take(2).joinToString()}; the licence screen shows this line (BN-250)",
                    )
                }
            }
        }
    }

    /** The FFMPEG_CONFIGURATION string compiled into libavutil. */
    fun ffmpegConfigureLine(strings: Set<String>): String? =
        strings.filter { it.startsWith("--") && "--target-os=" in it }.maxByOrNull { it.length }

    // A path value right after `=`, a quote or whitespace (optionally behind -I/-L/-B/--sysroot=):
    // POSIX absolute (/x...) or a Windows drive (C:\ or C:/).
    private val HOST_PATH = Regex("""(?<=[=\s'"])(?:-[ILB])?(/[^\s'"]+|[A-Za-z]:[\\/][^\s'"]*)""")

    /**
     * Host-absolute paths in an FFmpeg configure line (BN-250). The line is shown verbatim on the
     * licence notices screen, so it must name tools by bare name and carry no build-machine path.
     */
    fun configureHostPaths(configure: String): List<String> =
        HOST_PATH.findAll(configure).map { it.value }.distinct().toList()

    // ---- R2-10 / R2-11 / R19.16-02: inventory -------------------------------------------

    /** Every packaged `.so` has an inventory entry. */
    fun inventoryCoversLibs(libs: List<PackagedLib>, inventory: Inventory): List<String> =
        libs.map { it.name }.distinct().sorted().filter { inventory.forSo(it) == null }
            .map { "$it is packaged but has no third-party inventory entry (R2-10, R19.16-02)" }

    /** Every vendored `third_party/<dir>` has an inventory entry. */
    fun inventoryCoversVendored(dirs: List<String>, inventory: Inventory): List<String> =
        dirs.sorted().filter { dir -> inventory.components.none { it.vendoredDir == dir } }
            .map { "third_party/$it is vendored but has no inventory entry (R2-10)" }

    data class MavenModule(val group: String, val name: String, val version: String)

    /** Every resolved runtime Maven module has an inventory entry. */
    fun inventoryCoversMaven(modules: List<MavenModule>, inventory: Inventory): List<String> =
        modules.filter { inventory.forMaven(it.group, it.name) == null }
            .map { "${it.group}:${it.name}:${it.version} is on the runtime classpath but has no inventory entry (R2-10)" }

    /**
     * Structural checks: known kinds, unique ids, a licence text that exists for every entry
     * shown in the app, and LGPL/GPL only on native entries (LGPL ships only as separate `.so`
     * files, R2-08; GPL never, R2-07).
     */
    fun inventoryWellFormed(inventory: Inventory, licenseTextExists: (String) -> Boolean): List<String> = buildList {
        inventory.components.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { add("inventory: duplicate id $it") }
        for (c in inventory.components) {
            if (c.kind !in Inventory.KINDS) add("inventory: ${c.id} has unknown kind ${c.kind}")
            if (c.kind != "first-party") {
                val text = c.licenseText
                if (text == null) add("inventory: ${c.id} has no licenseText (the in-app screen must show the full text, R2-10)")
                else if (!licenseTextExists(text)) add("inventory: ${c.id} licenseText $text does not exist or is empty")
            }
            if (isGpl(c.license)) add("inventory: ${c.id} is ${c.license}; GPL components are not allowed (R2-07, R2-08)")
            if (c.kind == "jvm" && isLgpl(c.license)) add("inventory: ${c.id} is ${c.license} on the JVM classpath; LGPL ships only as separate .so files (R2-08)")
        }
    }

    // ---- R21.3-48: dependency licence report ------------------------------------------------

    /** A POM `<license><name>` that is GPL-family but not LGPL and not "with classpath exception". */
    fun isGpl(license: String): Boolean {
        val l = license.lowercase()
        if (isLgpl(l)) return false
        if ("classpath exception" in l || "classpath-exception" in l) return false
        return Regex("""(^|[^a-z])(a?gpl|general public license)""").containsMatchIn(l)
    }

    fun isLgpl(license: String): Boolean {
        val l = license.lowercase()
        return "lgpl" in l || "lesser general public" in l || "library general public" in l
    }

    /** POM licence names per module; GPL anywhere fails, LGPL on the JVM classpath fails (R2-08). */
    fun pomLicences(licencesByModule: Map<MavenModule, List<String>>): List<String> = licencesByModule.flatMap { (m, names) ->
        names.mapNotNull { name ->
            when {
                isGpl(name) -> "${m.group}:${m.name}:${m.version} declares licence \"$name\"; GPL dependencies are not allowed (R21.3-48)"
                isLgpl(name) -> "${m.group}:${m.name}:${m.version} declares licence \"$name\"; LGPL code must ship as a separate .so, not on the JVM classpath (R2-08)"
                else -> null
            }
        }
    }

    private val POM_LICENSE_NAME = Regex("""<license>\s*(?:<!--.*?-->\s*)*<name>\s*(.*?)\s*</name>""", RegexOption.DOT_MATCHES_ALL)

    fun pomLicenceNames(pom: String): List<String> = POM_LICENSE_NAME.findAll(pom).map { it.groupValues[1] }.toList()
}
