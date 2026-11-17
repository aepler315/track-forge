package dev.trackforge.player.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject

/**
 * §4 `folder_rules.tagMask` codec: a JSON object of per-field enables. Only disabled fields are
 * written (`{"GENRE":false,"YEAR":false}`); an empty mask is stored as null (= inherit).
 * Unknown field names (a newer build's fields) are ignored on read.
 */
object TagMaskJson {

    fun encode(disabled: Set<TagMaskField>): String? {
        if (disabled.isEmpty()) return null
        val fields = TagMaskField.entries.filter { it in disabled }
            .associate { it.name to JsonPrimitive(false) }
        return JsonObject(fields).toString()
    }

    fun decode(json: String?): Set<TagMaskField> {
        if (json.isNullOrBlank()) return emptySet()
        val obj = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return emptySet()
        return obj.mapNotNullTo(LinkedHashSet()) { (name, value) ->
            val enabled = (value as? JsonPrimitive)?.booleanOrNull ?: return@mapNotNullTo null
            if (enabled) null else TagMaskField.entries.firstOrNull { it.name == name }
        }
    }
}
