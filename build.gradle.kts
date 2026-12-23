plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

// BN-101 (D1, 2026-11-17): library modules without src/androidTest declare no instrumentation
// runner, so `connectedDebugAndroidTest` installed an empty test APK in each and failed with
// "Process crashed / 0 tests" (and spent daemon heap dexing APKs that hold no tests). Their
// androidTest variant stays off until the module gains instrumented sources.
subprojects {
    plugins.withId("com.android.library") {
        extensions.configure<com.android.build.api.variant.LibraryAndroidComponentsExtension> {
            val hasInstrumentedSources = project.file("src/androidTest").exists()
            beforeVariants(selector().all()) { variant ->
                if (!hasInstrumentedSources) variant.enableAndroidTest = false
            }
        }
    }
}

// BN-421: Robolectric downloads its Android runtime jars from Maven Central inside the test JVM,
// with no retry and outside Gradle's cache; on CI a refused download failed every UI test (run
// 51417667661). Gradle resolves them instead (retried, cached by setup-gradle) and Robolectric
// runs offline from the synced folder. A test that uses another `@Config(sdk = ...)` needs its
// jar added here; the versions are those of Robolectric's DefaultSdkProvider.
val robolectricRuntimeVersions = listOf(
    "8.0.0_r4-robolectric-r1-i7", // sdk 26
    "14-robolectric-10818077-i7", // sdk 34
    "15-robolectric-12650502-i7", // sdk 35, the default (targetSdk)
)
val syncRobolectricRuntime by tasks.registering(Sync::class) {
    // One detached configuration per version: in a shared one, conflict resolution keeps only the newest.
    robolectricRuntimeVersions.forEach { version ->
        from(
            configurations.detachedConfiguration(
                dependencies.create("org.robolectric:android-all-instrumented:$version@jar"),
            ),
        )
    }
    into(layout.buildDirectory.dir("robolectric-runtime"))
}
val robolectricRuntimeDir: String = layout.buildDirectory.dir("robolectric-runtime").get().asFile.path
subprojects {
    tasks.withType<Test>().configureEach {
        dependsOn(syncRobolectricRuntime)
        systemProperty("robolectric.offline", "true")
        systemProperty("robolectric.dependency.dir", robolectricRuntimeDir)
    }
}
