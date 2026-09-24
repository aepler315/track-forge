package dev.trackforge.player.core.common

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Parses a MusicBrainz recording-search JSON payload into [TagCandidate]s.
 * Network + UA/rate-limit live in the lookup; this is the testable core.
 */
object MusicBrainzRecordingParser {

    private val JSON = Json { ignoreUnknownKeys = true }

    fun parse(json: String): List<TagCandidate> {
        val root = runCatching { JSON.parseToJsonElement(json).jsonObject }.getOrNull() ?: return emptyList()
        val recordings = root["recordings"]?.jsonArray ?: return emptyList()
        return recordings.mapNotNull { el ->
            val o = el.jsonObject
            val title = o["title"]?.jsonPrimitive?.contentOrNull
            val artist = o["artist-credit"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
            val release = o["releases"]?.jsonArray?.firstOrNull()?.jsonObject
            val album = release?.get("title")?.jsonPrimitive?.contentOrNull
            val albumArtist = release?.get("artist-credit")?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
            val year = release?.get("date")?.jsonPrimitive?.contentOrNull
                ?.take(4)?.toIntOrNull()
            if (title.isNullOrBlank() && artist.isNullOrBlank()) return@mapNotNull null
            TagCandidate(
                title = title,
                artist = artist,
                album = album,
                albumArtist = albumArtist ?: artist,
                year = year,
                source = "musicbrainz",
            )
        }
    }
}
