// M2-A2 (BN-417): macrobenchmark skeleton. A com.android.test module that installs and drives the
// app's debug build (no extra build type in :app). Run on a device with
//   gradlew :benchmark:macro:connectedDebugAndroidTest
// Package C3 adds the gating macrobenchmarks (fling jank at 50k songs, R21.1-08 / R18.10-06; the NP
// transition). Debuggable/emulator errors are suppressed for the skeleton; gating numbers come from
// REF-P on a non-debuggable build (§21.5).
plugins {
    // AGP is already on the build classpath through the root project, so no version here.
    id("com.android.test")
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "dev.trackforge.player.benchmark.macro"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR,DEBUGGABLE,LOW-BATTERY,UNLOCKED"
    }
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

// Only the debug variant: the app's release build is minified and signed for sideload, and a
// benchmark build type in :app is not needed for the skeleton.
androidComponents {
    beforeVariants(selector().all()) { variant ->
        variant.enable = variant.buildType == "debug"
    }
}

dependencies {
    implementation(libs.benchmark.macro.junit4)
    implementation(libs.test.ext.junit)
    implementation(libs.test.runner)
    implementation(libs.test.uiautomator)
}
