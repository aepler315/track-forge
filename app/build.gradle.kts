// TrackForge app — applicationId verbatim from §0 (mixed-case kept), package/namespace lower-case per §A.6.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "dev.trackforge.player.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.TrackForge.player"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-m1"

        testInstrumentationRunner = "dev.trackforge.player.app.IsolatedTestRunner"

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    testOptions { unitTests.isIncludeAndroidResources = true; unitTests.all { it.useJUnitPlatform() } }

    buildFeatures {
        compose = true
        buildConfig = true
        // Consumer-side prefab: consume libtrackforge_engine .so published by :engine:audio.
        prefab = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // JUnit 5 jars (pulled into androidTest transitively by mockk) each
            // bundle these; the merge would otherwise fail on 6 duplicates.
            excludes += "/META-INF/LICENSE.md"
            excludes += "/META-INF/LICENSE-notice.md"
        }
        // Native libs come from :engine:audio prefab; do not reverse-unzip.
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    // Core modules
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:database"))
    implementation(project(":core:settings"))

    // Engine — consumes libtrackforge_engine.so + transitive native deps via prefab.
    // No externalNativeBuild block here: native build lives in :engine:audio (§A.6).
    implementation(project(":engine:audio"))

    // Feature modules
    implementation(project(":feature:folders"))
    implementation(project(":feature:songs"))
    implementation(project(":feature:queue"))
    implementation(project(":feature:nowplaying"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:playlists"))
    implementation(project(":feature:browse"))

    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.animation)
    implementation(libs.compose.foundation)

    // AndroidX
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.media)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)

    // Media3 — MediaLibraryService drives notification/lock-screen (§I). NOT used for decode (§2).
    implementation(libs.media3.session)
    implementation(libs.media3.common)
    implementation(libs.media3.exoplayer)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.work)

    // WorkManager (scanner workers)
    implementation(libs.work.runtime.ktx)

    // Logging
    implementation(libs.timber)

    // Debug tooling
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.leakcanary)

    // Testing
    testImplementation(libs.junit.vintage.engine)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.truth)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)

    // Instrumented tests — re-added alongside the first real androidTest sources
    // (app/src/androidTest/.../MainActivitySmokeTest.kt). These deps were removed
    // in 90a5d3c because the tree had no instrumented sources; the smoke test is
    // that first source.
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.test.core.ktx)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.rules)
    androidTestImplementation(libs.test.espresso.core)
    androidTestImplementation(libs.truth)
    androidTestImplementation(libs.room.runtime)
    androidTestImplementation(libs.mockk)
}