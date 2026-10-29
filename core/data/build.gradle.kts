plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.trackforge.player.core.data"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // The vintage engine (declared below) lets the JUnit4-style Robolectric tests keep
        // running under the platform launcher alongside the plain JUnit Jupiter tests
        // (FolderScannerTest) — without this, Jupiter tests silently execute as "0 tests".
        unitTests.all { it.useJUnitPlatform() }
    }
}

dependencies {
    implementation(libs.room.ktx)
    implementation(project(":core:model"))
    implementation(project(":core:database"))
    implementation(project(":core:common"))
    implementation(project(":core:settings"))
    // Native Oboe/decode surface (NativeAudioEngine → NativeEngine JNI).
    implementation(project(":engine:audio"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.work)
    // Processes @HiltWorker (ScanWorker) — the Dagger compiler above does not.
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.timber)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.truth)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)

    // Real in-memory Room DB test (FolderScannerRoomIntegrationTest) — Room needs an Android
    // Context, so this is Robolectric-backed rather than a plain JVM test. room-runtime is
    // `implementation` (not `api`) in :core:database, so it isn't on this module's compile
    // classpath by default; declare it directly since the test references Room/RoomDatabase.
    testImplementation(libs.room.runtime)
    testImplementation(libs.robolectric)
    testImplementation(libs.test.core.ktx)
    testImplementation(libs.junit.vintage.engine)
}
