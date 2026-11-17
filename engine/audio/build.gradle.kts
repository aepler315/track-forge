// :engine:audio — native C++ audio engine + Kotlin JNI surface (§B/§C).
// Builds libtrackforge_engine.so via CMake; publishes it to :app via prefab.
// LGPL invariant (§2): each third-party lib builds as its OWN shared library.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.trackforge.player.engine.audio"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        }

        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++20"
                arguments += "-DANDROID_STL=c++_shared"
            }
        }
    }

    // r28 defaults to 16 KB ELF alignment, including libc++_shared. Keep this pin;
    // imported prefab/prebuilt libraries must independently meet the same requirement.
    ndkVersion = "28.2.13676358"

    buildFeatures {
        // prefab: consume the Oboe AAR's prefab package (find_package(oboe)).
        prefab = true
        // prefabPublishing: publish libtrackforge_engine headers/.so to consumers (:app).
        prefabPublishing = true
    }

    // Registers libtrackforge_engine as a prefab-published library (§B.1).
    prefab {
        create("trackforge_engine") {
            headers = "src/main/cpp/engine"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1+"
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    // Package LGPL shared natives next to libtrackforge_engine.so (§2).
    // Layout: third_party/{ffmpeg,soxr,taglib}/prebuilts/<abi>/lib*.so
    sourceSets {
        getByName("main") {
            jniLibs.srcDirs(
                "src/main/cpp/third_party/ffmpeg/prebuilts",
                "src/main/cpp/third_party/soxr/prebuilts",
                "src/main/cpp/third_party/taglib/prebuilts",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    // Oboe: AAudio low-latency output (Apache-2.0, shared prefab library).
    implementation(libs.oboe)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.core.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.timber)

    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.core.ktx)
    androidTestImplementation(libs.truth)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
}