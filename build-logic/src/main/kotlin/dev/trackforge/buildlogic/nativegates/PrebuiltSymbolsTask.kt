package dev.trackforge.buildlogic.nativegates

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * `packagePrebuiltNativeSymbols` (BN-250): zips the unstripped copies of the vendored FFmpeg and
 * TagLib prebuilts as `<abi>/<so>` (the layout of AGP's `native-debug-symbols.zip`) plus a
 * `BUILD_IDS.txt` manifest, after checking each copy's GNU build ID against the shipped library.
 *
 * Not part of `check`: the unstripped copies exist only where the prebuilts were built (they are
 * git-ignored), so CI and fresh checkouts cannot run it.
 */
@DisableCachingByDefault(because = "Zips large local files; rerunning is cheaper than caching")
abstract class PrebuiltSymbolsTask : DefaultTask() {

    /** `engine/audio/src/main/cpp/third_party`. */
    @get:Internal
    abstract val thirdPartyDir: DirectoryProperty

    /** Vendored directory name to library file name, e.g. ffmpeg to libffmpeg.so. */
    @get:Input
    abstract val libraries: MapProperty<String, String>

    /** The stripped and unstripped libraries (for up-to-date checks only). */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputFile
    abstract val archive: RegularFileProperty

    @TaskAction
    fun pack() {
        val root = thirdPartyDir.get().asFile
        val entries = mutableListOf<Pair<PrebuiltSymbols.Entry, File>>()
        for ((dir, so) in libraries.get().toSortedMap()) {
            for (abi in Rules.SHIPPED_ABIS.sorted()) {
                val stripped = File(root, "$dir/prebuilts/$abi/$so")
                val unstripped = File(root, "$dir/symbols/$abi/$so")
                val entry = PrebuiltSymbols.Entry(
                    abi = abi,
                    name = so,
                    strippedId = stripped.takeIf { it.isFile }?.let { ElfBuildId.read(it.readBytes()) },
                    unstrippedId = unstripped.takeIf { it.isFile }?.let { ElfBuildId.read(it.readBytes()) },
                    unstrippedPresent = unstripped.isFile,
                )
                entries += entry to unstripped
            }
        }
        val violations = PrebuiltSymbols.verify(entries.map { it.first })
        if (violations.isNotEmpty()) {
            throw GradleException(
                "Prebuilt native symbols cannot be archived (${violations.size}):\n" + violations.joinToString("\n") { " - $it" },
            )
        }
        val out = archive.get().asFile
        out.parentFile.mkdirs()
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            for ((entry, file) in entries) {
                zip.putNextEntry(ZipEntry("${entry.abi}/${entry.name}"))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("BUILD_IDS.txt"))
            zip.write((entries.joinToString("\n", postfix = "\n") { PrebuiltSymbols.manifestLine(it.first) }).toByteArray())
            zip.closeEntry()
        }
        logger.lifecycle("Prebuilt native symbols (${entries.size} libraries): ${out.path} (${Rules.mb(out.length())})")
    }
}
