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