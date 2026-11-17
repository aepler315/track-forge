// :engine:audio — native C++ audio engine + Kotlin JNI surface (§B/§C).
// Builds libtrackforge_engine.so via CMake; publishes it to :app via prefab.
// LGPL invariant (§2): each third-party lib builds as its OWN shared library.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.trackforge.player.engine.audio"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // R1-05 / RB-05 (BN-192): x86 is not shipped.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++20"
                arguments += "-DANDROID_STL=c++_shared"
                // CI compile reuse (BN-161): opt-in so local builds keep their configuration.
                if (providers.gradleProperty("trackforge.ccache").orNull.toBoolean()) {
                    arguments += listOf("-DCMAKE_C_COMPILER_LAUNCHER=ccache", "-DCMAKE_CXX_COMPILER_LAUNCHER=ccache")
                }
            }
        }
    }

    // r28 defaults to 16 KB ELF alignment, including libc++_shared. Keep this pin;
    // imported prefab/prebuilt libraries must independently meet the same requirement.
    ndkVersion = "28.2.13676358"

    buildFeatures {
        // prefab: consume the Oboe AAR's prefab package (find_package(oboe)).
        prefab = true
        // prefabPublishing: publish libtrackforge_engine headers/.so to consumers (:app).
        prefabPublishing = true
    }

    // Registers libtrackforge_engine as a prefab-published library (§B.1).
    prefab {
        create("trackforge_engine") {
            headers = "src/main/cpp/engine"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1+"
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    // Package LGPL shared natives next to libtrackforge_engine.so (§2).
    // Layout: third_party/{ffmpeg,soxr,taglib}/prebuilts/<abi>/lib*.so
    sourceSets {
        getByName("main") {
            jniLibs.srcDirs(
                "src/main/cpp/third_party/ffmpeg/prebuilts",
                "src/main/cpp/third_party/soxr/prebuilts",
                "src/main/cpp/third_party/taglib/prebuilts",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // JVM tests (NativeBuildInfoLicenceTest, R21.3-48) use JUnit 5 like the other modules.
        unitTests.all { it.useJUnitPlatform() }
    }
}

dependencies {
    // Oboe: AAudio low-latency output (Apache-2.0, shared prefab library).
    implementation(libs.oboe)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.core.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.timber)

    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.core.ktx)
    androidTestImplementation(libs.truth)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
}

// --- Native host tests (§21.3 R21.3-01..05, gap test-ci-and-native-harness, BN-161) ----------
// Configures, builds and runs the CMake host test project in src/test/cpp (DSP bus, decode lanes,
// offline render harness, format matrix, reverb, tag logic) with cmake + ninja + ctest, and hooks
// it into `check`. When cmake, ninja or a host C++ compiler is missing the task logs why and does
// nothing, unless -PrequireNativeHostTests=true (or CI=true) turns that into a failure, so a runner
// image change can never silently drop native coverage. -PnativeHostSanitizer=address|thread builds
// a sanitizer variant into its own directory. The SDK's cmake/<version>/bin (which ships ninja) is
// searched after PATH.
abstract class NativeHostTestsTask @javax.inject.Inject constructor(
    private val execOps: org.gradle.process.ExecOperations,
) : DefaultTask() {
    @get:Internal abstract val sourceDir: DirectoryProperty
    @get:Internal abstract val binaryDir: DirectoryProperty
    @get:Input abstract val sanitizer: Property<String>
    @get:Input abstract val required: Property<Boolean>
    @get:Input abstract val searchPath: Property<String>
    @get:Input abstract val pathExt: Property<String>
    @get:Input @get:Optional abstract val sdkDir: Property<String>
    @get:Input @get:Optional abstract val cxx: Property<String>
    @get:Input abstract val useCcache: Property<Boolean>

    private val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    private fun candidates(name: String): List<String> =
        if (windows) {
            listOf(name) + pathExt.get().split(';').filter { it.isNotBlank() }.map { name + it.lowercase() }
        } else {
            listOf(name)
        }

    private fun sdkCmakeDirs(): List<File> {
        val sdk = sdkDir.orNull?.takeIf { it.isNotBlank() } ?: return emptyList()
        return File(sdk, "cmake").listFiles()?.filter { File(it, "bin").isDirectory }
            ?.sortedByDescending { it.name }?.map { File(it, "bin") }.orEmpty()
    }

    private fun find(name: String, extraDirs: List<File> = emptyList()): File? {
        val dirs = searchPath.get().split(File.pathSeparatorChar).filter { it.isNotBlank() }.map(::File) + extraDirs
        for (dir in dirs) {
            for (candidate in candidates(name)) {
                val f = File(dir, candidate)
                if (f.isFile && f.canExecute()) return f
            }
        }
        return null
    }

    private fun run(args: List<String>) {
        logger.lifecycle("> " + args.joinToString(" "))
        execOps.exec {
            commandLine(args)
            workingDir = binaryDir.get().asFile
        }
    }

    @TaskAction
    fun runTests() {
        val cmake = find("cmake", sdkCmakeDirs())
        val ninja = find("ninja", listOfNotNull(cmake?.parentFile) + sdkCmakeDirs())
        val ctest = cmake?.parentFile?.let { dir -> candidates("ctest").map { File(dir, it) }.firstOrNull { it.isFile } }
        val compiler = cxx.orNull?.takeIf { it.isNotBlank() }
            ?: listOf("c++", "g++", "clang++", "cl").firstNotNullOfOrNull { find(it)?.path }
        val missing = buildList {
            if (cmake == null) add("cmake")
            if (cmake != null && ctest == null) add("ctest (next to ${cmake.path})")
            if (ninja == null) add("ninja")
            if (compiler == null) add("a host C++ compiler (c++/g++/clang++/cl, or set CXX)")
        }
        if (missing.isNotEmpty()) {
            val what = missing.joinToString(", ")
            val hint = "Install them (for example CMake, Ninja and a GCC or Clang toolchain) to run the engine host suite."
            if (required.get()) {
                throw GradleException("Native host tests are required but cannot run: $what not found on PATH or in the Android SDK cmake directory. $hint")
            }
            logger.lifecycle("Native host tests SKIPPED: $what not found on PATH or in the Android SDK cmake directory. $hint")
            didWork = false
            return
        }
        val out = binaryDir.get().asFile.apply { mkdirs() }
        val configure = mutableListOf(
            cmake!!.path, "-S", sourceDir.get().asFile.path, "-B", out.path, "-G", "Ninja",
            "-DCMAKE_BUILD_TYPE=Debug", "-DCMAKE_MAKE_PROGRAM=${ninja!!.path}",
            "-DTF_SANITIZER=${sanitizer.get()}",
        )
        if (useCcache.get()) find("ccache")?.let { configure += "-DCMAKE_CXX_COMPILER_LAUNCHER=${it.path}" }
        run(configure)
        run(listOf(cmake.path, "--build", out.path, "--parallel"))
        run(listOf(ctest!!.path, "--test-dir", out.path, "--output-on-failure", "--timeout", "600"))
    }
}

val nativeHostSanitizer: Provider<String> = providers.gradleProperty("nativeHostSanitizer").orElse("")
val nativeHostTests = tasks.register<NativeHostTestsTask>("nativeHostTests") {
    group = "verification"
    description = "Builds and runs the engine C++ host tests (src/test/cpp) with cmake, ninja and ctest."
    sourceDir.set(layout.projectDirectory.dir("src/test/cpp"))
    binaryDir.set(layout.buildDirectory.dir(nativeHostSanitizer.map { "native-host-tests/" + it.ifBlank { "plain" } }))
    sanitizer.set(nativeHostSanitizer)
    required.set(
        providers.gradleProperty("requireNativeHostTests").map { it.toBoolean() }
            .orElse(providers.environmentVariable("CI").map { it.equals("true", ignoreCase = true) })
            .orElse(false),
    )
    searchPath.set(providers.environmentVariable("PATH").orElse(providers.environmentVariable("Path")).orElse(""))
    pathExt.set(providers.environmentVariable("PATHEXT").orElse(".EXE;.BAT;.CMD"))
    sdkDir.set(
        providers.environmentVariable("ANDROID_HOME")
            .orElse(providers.environmentVariable("ANDROID_SDK_ROOT"))
            .orElse(
                providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText.map { text ->
                    text.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("sdk.dir=") }
                        ?.removePrefix("sdk.dir=")?.replace("\\\\", "\\")?.replace("\\:", ":").orEmpty()
                },
            ),
    )
    cxx.set(providers.environmentVariable("CXX"))
    useCcache.set(providers.gradleProperty("trackforge.ccache").map { it.toBoolean() }.orElse(false))
}
tasks.named("check") { dependsOn(nativeHostTests) }