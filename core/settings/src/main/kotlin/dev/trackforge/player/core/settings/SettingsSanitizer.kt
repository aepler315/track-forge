package dev.trackforge.player.core.settings

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * §4 registry validation: every write (UI, typed accessors, JSON import) is coerced to the
 * declared type, range and option set. Invalid values fall back to the registry default.
 */
object SettingsSanitizer {
    private val listSerializer = ListSerializer(String.serializer())

    fun sanitize(def: SettingDefinition, input: String): String {
        val value = def.migrateValue(input)
        return when (def.type) {
            SettingControlType.TOGGLE -> value.toBooleanStrictOrNull()?.toString() ?: def.defaultValue
            SettingControlType.SLIDER -> sanitizeSlider(def, value)
            SettingControlType.DROPDOWN ->
                if (def.options.any { it.value == value }) value else def.defaultValue
            SettingControlType.MULTI_SELECT -> {
                val known = def.options.map { it.value }.toSet()
                val items = decodeList(value) ?: return def.defaultValue
                encode(items.filter { it in known }.distinct())
            }
            SettingControlType.LIST_EDITOR -> {
                val items = decodeList(value) ?: return def.defaultValue
                encode(items.filter { it.isNotBlank() })
            }
            else -> value
        }
    }

    private fun sanitizeSlider(def: SettingDefinition, value: String): String {
        val intRange = def.intRange
        val floatRange = def.floatRange
        return when {
            intRange != null -> {
                val n = (value.toIntOrNull() ?: value.toFloatOrNull()?.roundToInt() ?: def.defaultValue.toInt())
                    .coerceIn(intRange)
                val step = def.intStep.coerceAtLeast(1)
                val snapped = intRange.first + ((n - intRange.first).toFloat() / step).roundToInt() * step
                snapped.coerceIn(intRange).toString()
            }
            floatRange != null -> {
                val n = value.toFloatOrNull()?.takeIf { it.isFinite() } ?: def.defaultValue.toFloat()
                n.coerceIn(floatRange.start, floatRange.endInclusive).toString()
            }
            else -> value
        }
    }

    /**
     * JSON string array, or a comma-separated draft (legacy list editor input). Null when the
     * value is JSON but not an array of strings.
     */
    private fun decodeList(raw: String): List<String>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[")) {
            return runCatching { Json.decodeFromString(listSerializer, trimmed) }.getOrNull()
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("\"")) return null
        return trimmed.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun encode(items: List<String>): String = Json.encodeToString(listSerializer, items)
}
