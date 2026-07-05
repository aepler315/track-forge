# TrackForge app R8 rules.
# Media3 Player stub (EnginePlayerAdapter) is reflected by MediaSession; keep it.
-keep class dev.trackforge.player.app.media.** { *; }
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