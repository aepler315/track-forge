// M2-A2 (BN-416): shared JVM/Robolectric UI test rules. Consumers add it as `testImplementation`:
// the screenshot matrix (R21.3-52) and the accessibility checks (R18.9-07) live here once, so every
// screen package runs the same checks. Nothing here ships in the app.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.trackforge.player.core.testing"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.foundation)
    api(libs.compose.material3)
    api(libs.compose.ui.test)
    api(libs.compose.ui.test.manifest)
    api(libs.robolectric)
    api(libs.roborazzi)
    api(libs.roborazzi.compose)
    api(libs.roborazzi.junit.rule)
    api(libs.roborazzi.accessibility.check)
    api(libs.truth)
    api(libs.test.core.ktx)
    api(libs.androidx.activity.compose)
}
