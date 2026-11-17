package dev.trackforge.player.core.common

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * §9 sleep timer defaults: duration, fade length, finish-current-track.
 * Stored as JSON on `playback.sleepTimerDefaults`.
 */
object SleepTimer {

    /** Quick-start presets on the Now Playing long-press menu. */
    val PRESETS_MIN: List<Int> = listOf(15, 30, 45, 60)

    /** §19.3 Sleep timer defaults: 30 min, fade 10 s, finish-track on. */
    const val DEFAULT_FADE_SEC = 10

    /** §9 R9-20: finish-current-track waits at most this long past the duration. */
    const val FINISH_TRACK_CAP_MS = 10 * 60_000L

    data class Config(
        val durationMin: Int = 30,
        val fadeSec: Int = DEFAULT_FADE_SEC,
        val finishCurrent: Boolean = true,
    ) {
        fun clamp(): Config = copy(
            durationMin = durationMin.coerceIn(1, 180),
            fadeSec = fadeSec.coerceIn(0, 60),
        )
    }

    /** Countdown label (`m:ss`, or `h:mm:ss` past an hour). */
    fun formatRemaining(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun parseConfig(raw: String): Config {
        if (raw.isBlank()) return Config()
        return try {
            val obj = Json.parseToJsonElement(raw).jsonObject
            Config(
                durationMin = obj["durationMin"]?.jsonPrimitive?.intOrNull ?: 30,
                fadeSec = obj["fadeSec"]?.jsonPrimitive?.intOrNull ?: DEFAULT_FADE_SEC,
                finishCurrent = obj["finishCurrent"]?.jsonPrimitive?.booleanOrNull ?: true,
            ).clamp()
        } catch (_: Exception) {
            Config()
        }
    }

    fun encodeConfig(config: Config): String {
        val c = config.clamp()
        return buildJsonObject {
            put("durationMin", c.durationMin)
            put("fadeSec", c.fadeSec)
            put("finishCurrent", c.finishCurrent)
        }.toString()
    }
}
