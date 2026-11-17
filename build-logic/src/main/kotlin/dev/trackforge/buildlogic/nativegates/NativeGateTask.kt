package dev.trackforge.buildlogic.nativegates

import com.android.build.api.variant.BuiltArtifactsLoader
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject

/**
 * Runs a set of [Gate]s over the APKs of one variant (BN-193..BN-196). Native libraries are read
 * with the pinned NDK's `llvm-readelf` and `llvm-nm`; the APK layout with [ZipLayout].
 *
 * A report of every check (pass or fail) is written to [report]; any violation fails the task.
 */
@CacheableTask
abstract class NativeGateTask @Inject constructor(
    private val execOps: ExecOperations,
) : DefaultTask() {

    enum class Gate {
        /** R21.3-49 / RB-08: PT_LOAD p_align >= 16 KB on 64-bit ABIs, `.so` STORED and 16 KB aligned in the APK. */
        ALIGNMENT,

        /** R21.3-49 / RB-06 / RB-09 / RB-10 / R1-05: stripped, build IDs, one libc++, shipped ABIs, soxr SIMD. */
        PACKAGING,

        /** R21.1-11: arm64-v8a APK and native size budgets. */
        SIZE,

        /** R21.3-48 / R2-08 / R2-10: inventory coverage, FFmpeg LGPL-only, LGPL libraries kept separate. */
        LICENCE,
    }

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val apkDirectory: DirectoryProperty

    @get:Internal
    abstract val builtArtifactsLoader: Property<BuiltArtifactsLoader>

    @get:Input
    abstract val gates: SetProperty<Gate>

    @get:Input
    abstract val variantName: Property<String>

    /** The NDK root (`<sdk>/ndk/<pinned version>`). */
    @get:Input
    abstract val ndkDir: Property<String>

    @get:Input
    abstract val maxArm64ApkBytes: Property<Long>

    @get:Input
    abstract val maxArm64NativeBytes: Property<Long>

    /** False for debuggable variants, whose libraries may keep symbols; release must be stripped. */
    @get:Input
    abstract val requireStripped: Property<Boolean>

    /** Libraries allowed to lack a GNU build ID (prebuilts built before RB-06; see BN-194). */
    @get:Input
    abstract val buildIdExempt: SetProperty<String>

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val inventoryFile: RegularFileProperty

    /** Directory the inventory's `licenseText` paths resolve against. */
    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val licenseTextRoot: DirectoryProperty

    /** `engine/audio/src/main/cpp/third_party`; each sub-directory needs an inventory entry. */
    @get:Input
    @get:Optional
    abstract val vendoredDirNames: SetProperty<String>

    /** `third_party/soxr/prebuilts`, holding `<abi>/SOXR_BUILD.txt`. */
    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val soxrPrebuilts: DirectoryProperty

    @get:Input
    @get:Optional
    abstract val runtimeClasspath: Property<ResolvedComponentResult>

    /** Gradle user home, for reading cached POM licence declarations. */
    @get:Input
    @get:Optional
    abstract val gradleUserHome: Property<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    private val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    private fun tool(name: String): File {
        val hostTag = when {
            windows -> "windows-x86_64"
            System.getProperty("os.name").startsWith("Mac", ignoreCase = true) -> "darwin-x86_64"
            else -> "linux-x86_64"
        }
        val f = File(ndkDir.get(), "toolchains/llvm/prebuilt/$hostTag/bin/$name" + if (windows) ".exe" else "")
        if (!f.isFile) throw GradleException("${f.path} not found: install NDK ${File(ndkDir.get()).name} (R2-12)")
        return f
    }

    private fun exec(vararg args: String): String {
        val out = ByteArrayOutputStream()
        // stderr is dropped: readelf warns about benign note-section padding in some AARs' libraries.
        execOps.exec { spec ->
            spec.commandLine(*args)
            spec.standardOutput = out
            spec.errorOutput = ByteArrayOutputStream()
        }
        return out.toString(Charsets.UTF_8)
    }

    @TaskAction
    fun verify() {
        val loader = builtArtifactsLoader.get()
        val artifacts = loader.load(apkDirectory.get())
            ?: throw GradleException("No APK metadata in ${apkDirectory.get().asFile}")
        val apks = artifacts.elements.map { File(it.outputFile) }
        if (apks.isEmpty()) throw GradleException("No APKs in ${apkDirectory.get().asFile}")
        val readelf = tool("llvm-readelf")
        val nm = tool("llvm-nm")
        val enabled = gates.get()
        val scratch = temporaryDir.apply { deleteRecursively(); mkdirs() }

        val violations = mutableListOf<String>()
        val log = mutableListOf<String>()
        val allLibs = mutableListOf<PackagedLib>()
        val arm64ApkSizes = mutableListOf<Pair<File, Long>>()

        for (apk in apks) {
            val entries = ZipLayout.read(apk)
            val libs = mutableListOf<PackagedLib>()
            ZipFile(apk).use { zip ->
                for (e in entries.filter { it.name.startsWith("lib/") && it.name.endsWith(".so") }) {
                    val parts = e.name.split('/')
                    if (parts.size != 3) continue
                    val abi = parts[1]
                    val name = parts[2]
                    val bytes = zip.getInputStream(zip.getEntry(e.name)).use { it.readBytes() }
                    val tmp = File(scratch, "${apk.nameWithoutExtension}/$abi/$name").apply { parentFile.mkdirs(); writeBytes(bytes) }
                    val elf = ElfReport.parse(exec(readelf.path, *ElfReport.READELF_ARGS.toTypedArray(), tmp.path))
                    val defined = if (name == Rules.ENGINE || name == Rules.TAGS) {
                        parseDefinedSymbols(exec(nm.path, "-D", "--defined-only", tmp.path))
                    } else {
                        emptySet()
                    }
                    libs += PackagedLib(abi, name, elf, e.uncompressedSize, defined, printableStrings(bytes))
                }
            }
            val abis = libs.map { it.abi }.toSet()
            log += "${apk.name}: ${apk.length()} bytes, ABIs ${abis.sorted()}, ${libs.size} native libraries"
            if (Gate.ALIGNMENT in enabled) violations += Rules.zipAlignment(apk.name, entries)
            if (Gate.PACKAGING in enabled) violations += Rules.singleLibcxx(libs).map { "${apk.name}: $it" }
            if (abis == setOf("arm64-v8a")) arm64ApkSizes += apk to apk.length()
            allLibs += libs
        }

        if (Gate.ALIGNMENT in enabled) {
            violations += Rules.pageAlignment(allLibs)
            allLibs.filter { it.abi in Rules.ABIS_64_BIT }.forEach {
                log += "align ${it.abi}/${it.name}: ${it.elf.loadAlignments.joinToString { a -> "0x" + a.toString(16) }}"
            }
        }
        if (Gate.PACKAGING in enabled) {
            if (requireStripped.get()) violations += Rules.stripped(allLibs)
            violations += Rules.buildIds(allLibs, buildIdExempt.get())
            violations += Rules.shippedAbis(allLibs)
            violations += Rules.soxrSimd(allLibs)
            if (soxrPrebuilts.isPresent) {
                for (abi in allLibs.filter { it.name == Rules.SOXR }.map { it.abi }.distinct()) {
                    val record = soxrPrebuilts.get().asFile.resolve("$abi/SOXR_BUILD.txt").takeIf { it.isFile }?.readText()
                    violations += Rules.soxrBuildRecord(abi, record)
                }
            }
            allLibs.forEach { log += "lib ${it.abi}/${it.name}: ${it.uncompressedSize} bytes, debug_info=${it.elf.hasDebugInfo}, buildId=${it.elf.buildId ?: "none"}" }
        }
        if (Gate.SIZE in enabled) {
            val budgets = Rules.Budgets(maxArm64ApkBytes.get(), maxArm64NativeBytes.get())
            if (arm64ApkSizes.isEmpty()) {
                violations += "no arm64-v8a-only APK found; size budgets apply to the arm64-v8a split (R2.1-01, R21.1-11)"
            }
            for ((apk, size) in arm64ApkSizes) {
                val arm64 = allLibs.filter { it.abi == "arm64-v8a" }.distinctBy { it.name }
                violations += Rules.sizeBudgets(apk.name, size, arm64, budgets)
                log += "size ${apk.name}: APK ${Rules.mb(size)} (budget ${Rules.mb(budgets.maxArm64ApkBytes)}), " +
                    "native ${Rules.mb(arm64.sumOf { it.uncompressedSize })} (budget ${Rules.mb(budgets.maxArm64NativeBytes)})"
            }
        }
        if (Gate.LICENCE in enabled) {
            violations += Rules.linkage(allLibs)
            for (ff in allLibs.filter { it.name == Rules.FFMPEG }.distinctBy { it.abi }) {
                violations += Rules.ffmpegLicence(ff.abi, ff.strings)
                log += "ffmpeg ${ff.abi}: ${Rules.ffmpegConfigureLine(ff.strings)?.take(160) ?: "no configure line"}..."
            }
            val inventory = Inventory.parse(inventoryFile.get().asFile.readText())
            val textRoot = licenseTextRoot.get().asFile
            violations += Rules.inventoryWellFormed(inventory) { path ->
                textRoot.resolve(path).let { it.isFile && it.readText().isNotBlank() }
            }
            violations += Rules.inventoryCoversLibs(allLibs, inventory)
            violations += Rules.inventoryCoversVendored(vendoredDirNames.getOrElse(emptySet()).toList(), inventory)
            val modules = runtimeClasspath.orNull?.let { mavenModules(it) }.orEmpty()
            violations += Rules.inventoryCoversMaven(modules, inventory)
            val pomLicences = modules.associateWith { pomLicences(it) }
            violations += Rules.pomLicences(pomLicences)
            log += "inventory: ${inventory.components.size} components; ${modules.size} Maven modules on the runtime classpath; " +
                "${pomLicences.count { it.value.isEmpty() }} without a cached POM licence (covered by the inventory entry)"
            modules.forEach { m -> log += "maven ${m.group}:${m.name}:${m.version} -> ${inventory.forMaven(m.group, m.name)?.id ?: "MISSING"} ${pomLicences[m].orEmpty()}" }
        }

        val reportFile = report.get().asFile
        reportFile.parentFile.mkdirs()
        reportFile.writeText(
            buildString {
                appendLine("# ${variantName.get()} native gates: ${enabled.sorted().joinToString()}")
                appendLine(if (violations.isEmpty()) "RESULT: PASS" else "RESULT: FAIL (${violations.size})")
                violations.forEach { appendLine("FAIL $it") }
                log.forEach { appendLine(it) }
            },
        )
        if (violations.isNotEmpty()) {
            throw GradleException(
                "${variantName.get()} native gates failed (${violations.size}):\n" +
                    violations.joinToString("\n") { " - $it" } + "\nReport: ${reportFile.path}",
            )
        }
        logger.lifecycle("${variantName.get()} native gates (${enabled.sorted().joinToString()}) passed. Report: ${reportFile.path}")
    }

    private fun mavenModules(root: ResolvedComponentResult): List<Rules.MavenModule> {
        val seen = LinkedHashSet<Rules.MavenModule>()
        val visited = HashSet<ResolvedComponentResult>()
        val queue = ArrayDeque(listOf(root))
        while (queue.isNotEmpty()) {
            val c = queue.removeFirst()
            if (!visited.add(c)) continue
            (c.id as? ModuleComponentIdentifier)?.let { seen += Rules.MavenModule(it.group, it.module, it.version) }
            c.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { queue += it.selected }
        }
        return seen.sortedWith(compareBy({ it.group }, { it.name }))
    }

    private fun pomFile(group: String, name: String, version: String): File? {
        val home = gradleUserHome.orNull ?: return null
        val dir = File(home, "caches/modules-2/files-2.1/$group/$name/$version")
        return dir.listFiles()?.asSequence()?.map { File(it, "$name-$version.pom") }?.firstOrNull { it.isFile }
    }

    private val parentRegex = Regex("""<parent>\s*.*?<groupId>(.*?)</groupId>\s*.*?<artifactId>(.*?)</artifactId>\s*.*?<version>(.*?)</version>""", RegexOption.DOT_MATCHES_ALL)

    /** Licence names declared by the module's POM, following up to three parent POMs. */
    private fun pomLicences(m: Rules.MavenModule): List<String> {
        var coords: Triple<String, String, String>? = Triple(m.group, m.name, m.version)
        repeat(4) {
            val (g, a, v) = coords ?: return emptyList()
            val pom = pomFile(g, a, v)?.readText() ?: return emptyList()
            val names = Rules.pomLicenceNames(pom)
            if (names.isNotEmpty()) return names
            coords = parentRegex.find(pom)?.let { Triple(it.groupValues[1].trim(), it.groupValues[2].trim(), it.groupValues[3].trim()) }
        }
        return emptyList()
    }
}
