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
include(":core:ui") // M2-A3: shared SelectionMode / AddToPlaylistSheet (R18.2-06)

include(":engine:audio")

include(":feature:folders")
include(":feature:songs")
include(":feature:queue")
include(":feature:nowplaying")
include(":feature:settings")
include(":feature:playlists")
include(":feature:browse")