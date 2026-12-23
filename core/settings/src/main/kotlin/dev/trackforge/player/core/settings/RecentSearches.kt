package dev.trackforge.player.core.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * §7 [R7-20] / §19.7 Recent searches: the last [CAPACITY] submitted queries, newest first,
 * stored as a typed, versioned JSON value under the internal key
 * [SettingsKeys.RECENT_SEARCH_QUERIES] (§2 [R2-01], §4 [R4-14]):
 * `{"version":1,"queries":["…", …]}`.
 *
 * Pure codec and list rules; the store wiring (and the §19.7 toggle) is the search package's.
 * Nothing is recorded during an incognito session (§16), and a query that only differs in case
 * or surrounding whitespace moves to the front instead of adding a duplicate. Capacity N = 10
 * is the planned default (BN-450).
 */
object RecentSearches {
    const val KEY = SettingsKeys.RECENT_SEARCH_QUERIES
    const val VERSION = 1
    const val CAPACITY = 10

    /** Longest query kept; longer submissions are truncated rather than dropped. */
    const val MAX_QUERY_LENGTH = 200

    fun parse(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val element = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        val list = when (element) {
            // Legacy / hand-written bare array: read as version 0.
            is JsonArray -> element
            is JsonObject -> {
                val version = (element["version"] as? JsonPrimitive)?.intOrNull ?: return emptyList()
                // A payload from a newer app is not guessed at.
                if (version > VERSION) return emptyList()
                element["queries"] as? JsonArray ?: return emptyList()
            }
            else -> return emptyList()
        }
        return normalize(list.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull })
    }

    fun encode(queries: List<String>): String = buildJsonObject {
        put("version", VERSION)
        put("queries", buildJsonArray { normalize(queries).forEach { add(JsonPrimitive(it)) } })
    }.toString()

    /**
     * Returns the list after submitting [query]. Unchanged when [incognito] is on, when
     * [enabled] (the §19.7 toggle) is off, or when the query is blank.
     */
    fun record(current: List<String>, query: String, incognito: Boolean, enabled: Boolean = true): List<String> {
        if (incognito || !enabled) return current
        val clean = clean(query) ?: return current
        return normalize(listOf(clean) + current)
    }

    /** Removes one entry (case-insensitive), e.g. a swipe-to-delete on the recent list. */
    fun remove(current: List<String>, query: String): List<String> {
        val key = clean(query)?.lowercase() ?: return current
        return current.filterNot { it.lowercase() == key }
    }

    private fun clean(query: String): String? =
        query.trim().replace(Regex("\\s+"), " ").take(MAX_QUERY_LENGTH).takeIf { it.isNotEmpty() }

    private fun normalize(queries: List<String>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>(CAPACITY)
        for (q in queries) {
            val c = clean(q) ?: continue
            if (seen.add(c.lowercase())) out += c
            if (out.size == CAPACITY) break
        }
        return out
    }
}
