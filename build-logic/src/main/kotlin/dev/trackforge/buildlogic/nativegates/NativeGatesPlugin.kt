package dev.trackforge.buildlogic.nativegates

import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty

/** Configuration of the native gates for one application module (BN-193). */
abstract class NativeGatesExtension {
    /** The third-party inventory JSON (§2 [R2-10]). */
    abstract val inventoryFile: RegularFileProperty

    /** Directory the inventory's `licenseText` paths resolve against. */
    abstract val licenseTextRoot: DirectoryProperty

    /** `engine/audio/src/main/cpp/third_party`: every sub-directory needs an inventory entry. */
    abstract val thirdPartyDir: DirectoryProperty

    /** `third_party/soxr/prebuilts` with the per-ABI `SOXR_BUILD.txt` records. */
    abstract val soxrPrebuilts: DirectoryProperty

    /** Packaged libraries allowed to lack a GNU build ID; each needs a BN row. */
    abstract val buildIdExempt: SetProperty<String>

    /** Vendored dirs whose unstripped `symbols/<abi>/<so>` copies `packagePrebuiltNativeSymbols` zips (BN-250). */
    abstract val symbolLibraries: MapProperty<String, String>

    abstract val maxArm64ApkBytes: Property<Long>
    abstract val maxArm64NativeBytes: Property<Long>
}

/**
 * `trackforge.native-gates`: registers per variant, and wires into `check`:
 * - `verify<Variant>NativeAlignment`: [NativeGateTask.Gate.ALIGNMENT] (R21.3-49 16 KB part);
 * - `verify<Variant>NativePackaging`: [NativeGateTask.Gate.PACKAGING], plus [NativeGateTask.Gate.SIZE]
 *   on non-debuggable variants (R21.3-49, R21.1-11);
 * - `verify<Variant>Licences`: [NativeGateTask.Gate.LICENCE] (R21.3-48).
 */
class NativeGatesPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val ext = project.extensions.create("nativeGates", NativeGatesExtension::class.java).apply {
            maxArm64ApkBytes.convention(Rules.PLAN_BUDGETS.maxArm64ApkBytes)
            maxArm64NativeBytes.convention(Rules.PLAN_BUDGETS.maxArm64NativeBytes)
            buildIdExempt.convention(emptySet())
            symbolLibraries.convention(mapOf("ffmpeg" to Rules.FFMPEG, "taglib" to Rules.TAGLIB))
        }
        // BN-250: unstripped copies of the vendored prebuilts, zipped for crash symbolication.
        // Not wired into `check`; the copies exist only where build_android_lgpl.sh ran.
        project.tasks.register("packagePrebuiltNativeSymbols", PrebuiltSymbolsTask::class.java) { t ->
            t.group = "build"
            t.description = "Zips the unstripped FFmpeg/TagLib prebuilts (third_party/<lib>/symbols) after matching their build IDs (BN-250)."
            t.thirdPartyDir.set(ext.thirdPartyDir)
            t.libraries.set(ext.symbolLibraries)
            t.sources.from(
                ext.thirdPartyDir.map { dir ->
                    dir.asFileTree.matching { it.include("*/prebuilts/*/lib*.so", "*/symbols/*/lib*.so") }
                },
            )
            t.archive.set(project.layout.buildDirectory.file("outputs/native-debug-symbols/prebuilt/prebuilt-native-symbols.zip"))
        }
        project.plugins.withId("com.android.application") {
            val components = project.extensions.getByType(ApplicationAndroidComponentsExtension::class.java)
            // sdkComponents.ndkDirectory has no value at task-graph time in AGP 8.7, so resolve the
            // pinned NDK (android.ndkVersion, R2-12) under the SDK directory instead.
            var ndkVersion: String? = null
            components.finalizeDsl { ndkVersion = it.ndkVersion }
            val ndkDir = components.sdkComponents.sdkDirectory.map { sdk ->
                val version = ndkVersion ?: error("android.ndkVersion must be pinned for the native gates (R2-12)")
                sdk.asFile.resolve("ndk/$version").absolutePath
            }
            val gradleUserHome = project.gradle.gradleUserHomeDir.absolutePath
            components.onVariants { variant ->
                val cap = variant.name.replaceFirstChar { it.uppercase() }
                val debuggable = variant.debuggable
                val runtimeRoot = variant.runtimeConfiguration.incoming.resolutionResult.rootComponent
                fun register(taskName: String, gateSet: Set<NativeGateTask.Gate>, description: String) =
                    project.tasks.register(taskName, NativeGateTask::class.java) { t ->
                        t.group = "verification"
                        t.description = description
                        t.apkDirectory.set(variant.artifacts.get(SingleArtifact.APK))
                        t.builtArtifactsLoader.set(variant.artifacts.getBuiltArtifactsLoader())
                        t.gates.set(gateSet)
                        t.variantName.set(variant.name)
                        t.ndkDir.set(ndkDir)
                        t.requireStripped.set(!debuggable)
                        t.maxArm64ApkBytes.set(ext.maxArm64ApkBytes)
                        t.maxArm64NativeBytes.set(ext.maxArm64NativeBytes)
                        t.buildIdExempt.set(ext.buildIdExempt)
                        if (NativeGateTask.Gate.PACKAGING in gateSet) t.soxrPrebuilts.set(ext.soxrPrebuilts)
                        if (NativeGateTask.Gate.LICENCE in gateSet) {
                            t.inventoryFile.set(ext.inventoryFile)
                            t.licenseTextRoot.set(ext.licenseTextRoot)
                            t.vendoredDirNames.set(
                                ext.thirdPartyDir.map { dir ->
                                    dir.asFile.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }
                                        ?.map { it.name }?.toSet().orEmpty()
                                },
                            )
                            t.runtimeClasspath.set(runtimeRoot)
                            t.gradleUserHome.set(gradleUserHome)
                        }
                        t.report.set(project.layout.buildDirectory.file("reports/native-gates/${variant.name}-$taskName.txt"))
                    }

                val alignment = register(
                    "verify${cap}NativeAlignment",
                    setOf(NativeGateTask.Gate.ALIGNMENT),
                    "16 KB page alignment of every .so in the ${variant.name} APKs (R21.3-49, RB-08).",
                )
                val packaging = register(
                    "verify${cap}NativePackaging",
                    if (debuggable) setOf(NativeGateTask.Gate.PACKAGING) else setOf(NativeGateTask.Gate.PACKAGING, NativeGateTask.Gate.SIZE),
                    "Stripped libraries, build IDs, one libc++, release ABIs, soxr SIMD" +
                        (if (debuggable) "" else " and the arm64-v8a size budgets") + " for ${variant.name} (R21.3-49, R21.1-11).",
                )
                val licences = register(
                    "verify${cap}Licences",
                    setOf(NativeGateTask.Gate.LICENCE),
                    "Third-party inventory coverage, FFmpeg LGPL-only and separate LGPL libraries for ${variant.name} (R21.3-48).",
                )
                project.tasks.named("check").configure { it.dependsOn(alignment, packaging, licences) }
            }
        }
    }
}
