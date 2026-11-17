pluginManagement {
    // TrackForge's own Gradle plugins (native packaging, 16 KB, size and licence gates; BN-193).
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}

dependencyResolutionManagement {
    @Suppress("UnstableApiUsage")
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "TrackForge"

include(":app")

include(":core:common")
include(":core:model")
include(":core:database")
include(":core:data")
include(":core:settings")
// M2-A2 (BN-418): shared adaptive UI (list-detail helper) and shared Robolectric screenshot /
// accessibility test rules that every feature module reuses as a testImplementation.
include(":core:ui")
include(":core:testing")

include(":engine:audio")

include(":feature:folders")
include(":feature:songs")
include(":feature:queue")
include(":feature:nowplaying")
include(":feature:settings")
include(":feature:playlists")
include(":feature:browse")
// M2-A2: Search is its own route and module (R18.1-01); C1 moves the search logic in later.
include(":feature:search")

// M2-A2 (BN-417): benchmark skeletons. Micro runs on a device as an instrumented library test;
// macro is a com.android.test module that drives the app's debug build.
include(":benchmark:micro")
include(":benchmark:macro")
