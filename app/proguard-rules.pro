# TrackForge app R8 rules.
# (dev.trackforge.player.app.media.** keep removed — EnginePlayerAdapter package no longer
# exists; TrackForgePlayer is a SimpleBasePlayer reached directly, not via reflection.)
-keep class dev.trackforge.player.engine.audio.** { *; }
-keep class androidx.media3.** { *; }
-keepclassmembers class * extends androidx.media3.common.Player { *; }

# Room (M1 entities are persisted by name).
-keep class dev.trackforge.player.core.model.** { *; }

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}