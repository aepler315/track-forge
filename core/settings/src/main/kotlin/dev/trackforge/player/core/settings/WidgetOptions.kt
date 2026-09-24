package dev.trackforge.player.core.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Per-widget (and default) theme + transparency for §18.7 / `ui.widgetOptions`. */
data class WidgetStyle(
    val theme: String = WidgetOptions.THEME_SYSTEM,
    val transparency: Int = 0,
)

/**
 * Stored as JSON object keyed by `"default"` or appWidgetId:
 * `{"default":{"theme":"system","transparency":0},"12":{"theme":"dark","transparency":40}}`.
 */
object WidgetOptions {
    const val KEY = "ui.widgetOptions"
    const val DEFAULT_ID = "default"
    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"
    val THEMES = listOf(THEME_SYSTEM, THEME_LIGHT, THEME_DARK)
    val DEFAULT = WidgetStyle()

    /** Fully-qualified provider classes (app module) → editor labels. */
    val PROVIDERS = listOf(
        "dev.trackforge.player.app.widget.BarWidgetProvider" to "4×1 bar",
        "dev.trackforge.player.app.widget.ArtWidgetProvider" to "4×2 art",
        "dev.trackforge.player.app.widget.QueueWidgetProvider" to "4×4 queue",
    )

    fun parse(raw: String): Map<String, WidgetStyle> {
        if (raw.isBlank()) return mapOf(DEFAULT_ID to DEFAULT)
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return mapOf(DEFAULT_ID to DEFAULT)
        val out = linkedMapOf<String, WidgetStyle>()
        for ((key, value) in root) {
            val obj = value as? JsonObject ?: continue
            if (key != DEFAULT_ID && key.toIntOrNull() == null) continue
            out[key] = styleFrom(obj)
        }
        if (DEFAULT_ID !in out) out[DEFAULT_ID] = DEFAULT
        return out
    }

    fun encode(map: Map<String, WidgetStyle>): String {
        val merged = if (map.containsKey(DEFAULT_ID)) map else map + (DEFAULT_ID to DEFAULT)
        return buildJsonObject {
            for ((key, style) in merged) {
                if (key != DEFAULT_ID && key.toIntOrNull() == null) continue
                put(
                    key,
                    buildJsonObject {
                        put("theme", normalizeTheme(style.theme))
                        put("transparency", style.transparency.coerceIn(0, 80))
                    },
                )
            }
        }.toString()
    }

    fun styleFor(map: Map<String, WidgetStyle>, widgetId: Int): WidgetStyle =
        map[widgetId.toString()] ?: map[DEFAULT_ID] ?: DEFAULT

    fun set(map: Map<String, WidgetStyle>, id: String, style: WidgetStyle): Map<String, WidgetStyle> {
        val key = if (id == DEFAULT_ID || id.toIntOrNull() != null) id else return map
        return map + (key to WidgetStyle(normalizeTheme(style.theme), style.transparency.coerceIn(0, 80)))
    }

    fun prune(map: Map<String, WidgetStyle>, liveIds: Set<Int>): Map<String, WidgetStyle> {
        val keep = liveIds.map { it.toString() }.toSet() + DEFAULT_ID
        val pruned = map.filterKeys { it in keep }.toMutableMap()
        if (DEFAULT_ID !in pruned) pruned[DEFAULT_ID] = DEFAULT
        return pruned
    }

    fun isDark(style: WidgetStyle, systemNight: Boolean): Boolean = when (style.theme) {
        THEME_LIGHT -> false
        THEME_DARK -> true
        else -> systemNight
    }

    /** ARGB background: [transparency] is 0–80 percent of see-through. */
    fun backgroundArgb(style: WidgetStyle, dark: Boolean): Int {
        val alpha = ((100 - style.transparency.coerceIn(0, 80)) * 255 / 100).coerceIn(51, 255)
        val rgb = if (dark) 0x121212 else 0xF5F5F5
        return (alpha shl 24) or rgb
    }

    fun foregroundArgb(dark: Boolean): Int = if (dark) 0xFFFFFFFF.toInt() else 0xFF212121.toInt()

    private fun styleFrom(obj: JsonObject): WidgetStyle {
        val theme = normalizeTheme(obj["theme"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val transparency = obj["transparency"]?.jsonPrimitive?.intOrNull?.coerceIn(0, 80) ?: 0
        return WidgetStyle(theme, transparency)
    }

    private fun normalizeTheme(raw: String): String = if (raw in THEMES) raw else THEME_SYSTEM
}
