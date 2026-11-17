// M2-A2 (BN-417): microbenchmark skeleton (androidx.benchmark, §21.1 / §21.5). Benchmarks are
// instrumented tests: run them on a device with
//   gradlew :benchmark:micro:connectedDebugAndroidTest
// Later packages add real targets (search ranking, sort keys, list projections) next to the
// trivial one here. The debuggable/emulator errors are suppressed so the skeleton runs anywhere;
// numbers that gate anything must come from REF-P on a release-like build (§21.5).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "dev.trackforge.player.benchmark.micro"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.benchmark.junit4.AndroidBenchmarkRunner"
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR,DEBUGGABLE,LOW-BATTERY,UNLOCKED"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    androidTestImplementation(project(":core:common"))
    androidTestImplementation(libs.benchmark.junit4)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext.junit)
    androidTestImplementation(libs.truth)
}
