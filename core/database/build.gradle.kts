plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.trackforge.player.core.database"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // MigrationTestHelper reads schemas/<db>/<version>.json from assets.
    sourceSets.getByName("test").assets.srcDir("$projectDir/schemas")
    // The same schemas for the on-device copies of the migration tests (D1, real SQLite).
    sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // JUnit Platform runs the Jupiter tests (AppMigrationsTest); the vintage engine runs the
        // JUnit4-style Robolectric migration tests alongside them. Without this, Jupiter tests
        // silently execute as "0 tests".
        unitTests.all { it.useJUnitPlatform() }
    }
}

// Room schema history: every version bump writes core/database/schemas/<version>.json for
// review, so future migrations can be written and tested instead of wiping user data.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core:model"))
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.room.testing)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.test.core.ktx)
    testImplementation(libs.junit.vintage.engine)
    testImplementation(libs.mockk)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.truth)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.core.ktx)
}
