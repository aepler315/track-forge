package dev.trackforge.player.core.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * §17 / §19.12 Android Auto browse tabs. Stored as a JSON string array.
 * Blank/invalid → Artists, Albums, Playlists, Songs. Empty selection falls back to that default.
 * §19.12 offers exactly Artists · Albums · Playlists · Songs (M2-A4, BN-445): a stored legacy
 * `folders` id is ignored on read, never offered.
 */
object AndroidAutoTabs {
    const val KEY = "devices.androidAutoTabs"
    const val ENABLED_KEY = "devices.androidAuto"

    val ALL = listOf("artists", "albums", "playlists", "songs")
    val DEFAULT = listOf("artists", "albums", "playlists", "songs")

    fun parse(raw: String): List<String> {
        if (raw.isBlank()) return DEFAULT
        val ids = runCatching {
            Json.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
                el.jsonPrimitive.content.takeIf { it in ALL }
            }
        }.getOrNull() ?: return DEFAULT
        val seen = linkedSetOf<String>()
        for (id in ids) seen.add(id)
        return seen.toList().ifEmpty { DEFAULT }
    }

    fun label(id: String): String = when (id) {
        "artists" -> "Artists"
        "albums" -> "Albums"
        "playlists" -> "Playlists"
        "songs" -> "Songs"
        else -> id
    }
}
