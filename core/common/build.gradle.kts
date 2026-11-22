plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "dev.trackforge.player.core.common"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        // AGP's default unit test task only recognizes JUnit4-style tests; without this, every
        // JUnit Jupiter @Test in this module silently runs as "0 tests" instead of failing loudly.
        unitTests.all {
            it.useJUnitPlatform()
            // TraceabilityCheckTest (R21.4-02) reads these, so a change re-runs the test.
            it.inputs.file(rootProject.file("docs/traceability.md")).withPropertyName("traceabilityTable")
            it.inputs.file(rootProject.file("trackforge-design-plan.md")).withPropertyName("designPlan")
            // EqResponseTest (BN-230) checks the port against the C++-generated EQ vectors.
            it.inputs.file(rootProject.file("engine/audio/src/test/cpp/eq_vectors.tsv")).withPropertyName("eqVectors")
        }
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.core.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.truth)
    testImplementation(libs.icu4j)
    testImplementation(libs.kotlinx.coroutines.test)
}