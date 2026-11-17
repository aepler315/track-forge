package dev.trackforge.player.core.settings

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * §19.15 "Experimental flags" screen, empty at launch (BN-266). [KNOWN] lists the flags this build
 * understands; the `advanced.experimental` value is the JSON list of enabled flag ids. Ids this
 * build does not know (from a newer build's export) are dropped on read, so a stale flag can never
 * switch anything on.
 */
object ExperimentalFlags {
    const val KEY = "advanced.experimental"

    data class Flag(val id: String, val title: String, val summary: String)

    /** Empty at launch (plan §19.15). Add a flag here together with the code that reads it. */
    val KNOWN: List<Flag> = emptyList()

    private val json = Json { ignoreUnknownKeys = true }

    fun enabled(raw: String, known: List<Flag> = KNOWN): Set<String> {
        val ids = runCatching { json.decodeFromString(ListSerializer(String.serializer()), raw) }.getOrDefault(emptyList())
        val knownIds = known.mapTo(HashSet()) { it.id }
        return ids.filterTo(LinkedHashSet()) { it in knownIds }
    }

    fun encode(enabled: Set<String>): String =
        json.encodeToString(ListSerializer(String.serializer()), enabled.sorted())

    fun isOn(raw: String, id: String, known: List<Flag> = KNOWN): Boolean = id in enabled(raw, known)
}
