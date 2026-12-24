// TrackForge app — applicationId verbatim from §0 (mixed-case kept), package/namespace lower-case per §A.6.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    // Native packaging, 16 KB alignment, size budget and licence gates (BN-193..BN-196).
    id("trackforge.native-gates")
}

android {
    namespace = "dev.trackforge.player.app"
    compileSdk = 35
    // R2-12 / RB-04 (BN-192): the NDK is pinned here too. Without it AGP had no NDK to strip
    // with and packaged every native library unstripped (BN-011).
    ndkVersion = "28.2.13676358"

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
            // RB-06: keep a symbol-table copy of the native libraries; the APK ships them stripped.
            ndk { debugSymbolLevel = "SYMBOL_TABLE" }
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

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.useJUnitPlatform()
            // M2-A2 (BN-416): Roborazzi records the screenshot matrix on every run; comparing
            // against committed goldens is opt-in (-Ptrackforge.roborazzi.verify=true), because
            // Windows-rendered goldens do not match Linux CI.
            val verify = providers.gradleProperty("trackforge.roborazzi.verify").orNull.toBoolean()
            it.systemProperty(if (verify) "roborazzi.test.verify" else "roborazzi.test.record", "true")
            it.maxHeapSize = "2g"
        }
    }

    // R2.1-01 / RB-05 (BN-192): personal sideload ships one APK per release ABI, with no universal
    // APK and no x86. -Ptrackforge.universalApk=true adds a 3-ABI universal APK for local use only;
    // it is never a release artifact. Debug splits the same way: the emulator installs
    // app-x86_64-debug.apk, and `installDebug` picks the matching split by itself.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = providers.gradleProperty("trackforge.universalApk").orNull.toBoolean()
        }
    }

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
    // M2-A2: Search route module (R18.1-01) and the adaptive shell (R18.0a-02).
    implementation(project(":feature:search"))
    implementation(project(":core:ui"))

    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.animation)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3.adaptive.navigation.suite)
    implementation(libs.compose.material3.windowsizeclass)
    implementation(libs.material3.adaptive)

    implementation(libs.coil.compose)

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
    // M2-A2: screenshot matrix + accessibility checks (R21.3-52, R18.9-07) and nav tests.
    testImplementation(project(":core:testing"))
    testImplementation(libs.androidx.navigation.testing)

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

// --- Native packaging, 16 KB alignment, size budget and licence gates (BN-193..BN-196) ---------
// verify<Variant>NativeAlignment, verify<Variant>NativePackaging and verify<Variant>Licences run
// from `check` and on their own. Reports land in build/reports/native-gates/.
nativeGates {
    inventoryFile.set(rootProject.layout.projectDirectory.file("feature/settings/src/main/assets/licenses/inventory.json"))
    licenseTextRoot.set(rootProject.layout.projectDirectory.dir("feature/settings/src/main/assets/licenses"))
    thirdPartyDir.set(rootProject.layout.projectDirectory.dir("engine/audio/src/main/cpp/third_party"))
    soxrPrebuilts.set(rootProject.layout.projectDirectory.dir("engine/audio/src/main/cpp/third_party/soxr/prebuilts"))
    // Every packaged library must carry a GNU build ID. BN-250 rebuilt FFmpeg and TagLib with
    // --build-id=sha1 and emptied this list (it held both under BN-194); keep it empty.
    buildIdExempt.set(emptySet())
}

// The gate rules have JVM unit tests in the build-logic included build. Run them with the app's
// unit tests, so `testDebugUnitTest` and `check` cover them.
tasks.matching { it.name == "testDebugUnitTest" || it.name == "check" }.configureEach {
    dependsOn(gradle.includedBuild("build-logic").task(":test"))
}