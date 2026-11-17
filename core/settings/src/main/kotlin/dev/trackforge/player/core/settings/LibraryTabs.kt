package dev.trackforge.player.core.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** One library tab in the §18.1 strip (NP/Settings are not part of this editor). */
data class LibraryTab(
    val id: String,
    val label: String,
    val enabled: Boolean = true,
)

/**
 * §19.8 Library views (BN-002): Artists · Albums · Songs, reorder/hide, at least one visible.
 * Folders, Playlists and Search are fixed primary destinations and Queue is a toolbar action,
 * so the legacy folders/playlists/queue entries of the stored six-id list are tolerated on
 * parse but never customize navigation ([libraryViews]). Stored as JSON
 * `[{"id":"artists","on":true}, ...]` under the unchanged key `ui.libraryTabs` (R19-06).
 *
 * Requirements: §18.1 [R18.1-02] reorderable, hideable Artists · Albums · Songs with at least
 * one view available, and §19.8 [R19.8-01] the editor refuses to hide the last one
 * ([toggleLibraryView]); §18.1 [R18.1-03] / §19.8 [R19.8-02] the legacy six-tab value is read
 * as-is, folders/playlists/queue ids are ignored (never deleted) and the stored value is not
 * rewritten by reading it ([parse], [libraryViews]).
 */
object LibraryTabs {
    val VIEW_IDS = setOf("songs", "albums", "artists")

    /** Legacy source/queue preferences remain stored, but no longer customize primary navigation. */
    fun libraryViews(tabs: List<LibraryTab>): List<LibraryTab> =
        tabs.filter { it.id in VIEW_IDS && it.enabled }
            .ifEmpty { listOf(ALL.first { it.id == "songs" }) }

    /** Keep at least one actual Library view enabled, independently of legacy destinations. */
    fun toggleLibraryView(tabs: List<LibraryTab>, id: String): List<LibraryTab> {
        if (id !in VIEW_IDS) return tabs
        if (tabs.any { it.id == id && it.enabled } && libraryViews(tabs).size == 1) return tabs
        return toggle(tabs, id)
    }


    const val KEY = "ui.libraryTabs"

    val ALL: List<LibraryTab> = listOf(
        LibraryTab("artists", "Artists"),
        LibraryTab("albums", "Albums"),
        LibraryTab("songs", "Songs"),
        LibraryTab("folders", "Folders"),
        LibraryTab("playlists", "Playlists"),
        LibraryTab("queue", "Queue"),
    )

    fun parse(raw: String): List<LibraryTab> {
        if (raw.isBlank()) return ALL
        val entries = runCatching {
            Json.parseToJsonElement(raw).jsonArray.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val on = obj["on"]?.jsonPrimitive?.booleanOrNull ?: true
                id to on
            }
        }.getOrNull() ?: return ALL
        return normalize(entries)
    }

    fun encode(tabs: List<LibraryTab>): String = buildJsonArray {
        for (tab in normalize(tabs.map { it.id to it.enabled })) {
            add(
                buildJsonObject {
                    put("id", tab.id)
                    put("on", tab.enabled)
                },
            )
        }
    }.toString()

    fun toggle(tabs: List<LibraryTab>, id: String): List<LibraryTab> {
        val current = parse(encode(tabs))
        val target = current.firstOrNull { it.id == id } ?: return current
        if (target.enabled && current.count { it.enabled } == 1) return current
        return current.map { if (it.id == id) it.copy(enabled = !it.enabled) else it }
    }

    fun move(tabs: List<LibraryTab>, from: Int, to: Int): List<LibraryTab> {
        val current = parse(encode(tabs)).toMutableList()
        if (from !in current.indices || to !in current.indices) return current
        current.add(to, current.removeAt(from))
        return current
    }

    fun visibleIds(tabs: List<LibraryTab>): List<String> = tabs.filter { it.enabled }.map { it.id }

    private fun normalize(entries: List<Pair<String, Boolean>>): List<LibraryTab> {
        val known = ALL.associateBy { it.id }
        val seen = linkedSetOf<String>()
        val out = mutableListOf<LibraryTab>()
        for ((id, on) in entries) {
            val spec = known[id] ?: continue
            if (!seen.add(id)) continue
            out += spec.copy(enabled = on)
        }
        for (spec in ALL) {
            if (spec.id !in seen) out += spec
        }
        if (out.none { it.enabled }) {
            out[0] = out[0].copy(enabled = true)
        }
        return out
    }
}
