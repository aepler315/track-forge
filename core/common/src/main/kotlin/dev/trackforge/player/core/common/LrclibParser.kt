package dev.trackforge.player.core.common

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** LRCLIB get-by-track JSON (§15). Prefers synced LRC, falls back to plain text. */
data class LrclibLyrics(
    val body: String,
    val synced: Boolean,
)

object LrclibParser {

    private val JSON = Json { ignoreUnknownKeys = true }

    fun parse(json: String): LrclibLyrics? {
        val root = runCatching { JSON.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
        val synced = string(root, "syncedLyrics")
        if (!synced.isNullOrBlank()) return LrclibLyrics(body = synced.trim(), synced = true)
        val plain = string(root, "plainLyrics")
        if (!plain.isNullOrBlank()) return LrclibLyrics(body = plain.trim(), synced = false)
        return null
    }

    private fun string(obj: JsonObject, key: String): String? {
        val el = obj[key] ?: return null
        if (el is JsonNull) return null
        return el.jsonPrimitive.contentOrNull
    }
}
