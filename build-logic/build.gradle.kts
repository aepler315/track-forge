plugins {
    `java-gradle-plugin`
    alias(libs.plugins.kotlin.jvm)
}

group = "dev.trackforge.buildlogic"

// Target 17 bytecode with whatever JDK runs Gradle (CI runs 17 and 21), like every other module.
// A jvmToolchain(17) here would need a JDK 17 install or a toolchain resolver in this included
// build's settings, and the build-logic plugin is applied to every configuration of :app.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    compileOnly("com.android.tools.build:gradle:${libs.versions.agp.get()}")
    // groovy.json.JsonSlurper parses the inventory; Gradle provides Groovy at runtime.
    compileOnly(localGroovy())
    testImplementation(localGroovy())
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.truth)
}

gradlePlugin {
    plugins {
        create("nativeGates") {
            id = "trackforge.native-gates"
            implementationClass = "dev.trackforge.buildlogic.nativegates.NativeGatesPlugin"
        }
    }
}

// The integration tests run the NDK's llvm-readelf over the vendored prebuilts when the NDK is
// installed, and skip with a reason when it is not.
val repoRoot: File = rootDir.parentFile
val sdkDirForTests: Provider<String> = providers.environmentVariable("ANDROID_HOME")
    .orElse(providers.environmentVariable("ANDROID_SDK_ROOT"))
    .orElse(
        providers.fileContents(layout.projectDirectory.file("../local.properties")).asText.map { text ->
            text.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("sdk.dir=") }
                ?.removePrefix("sdk.dir=")?.replace("\\\\", "\\")?.replace("\\:", ":").orEmpty()
        },
    )
    .orElse("")

tasks.test {
    useJUnitPlatform()
    systemProperty("trackforge.repoRoot", repoRoot.absolutePath)
    systemProperty("trackforge.sdkDir", sdkDirForTests.get())
}
