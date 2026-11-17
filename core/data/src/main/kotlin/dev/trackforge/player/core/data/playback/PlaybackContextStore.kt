package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.first

/**
 * §9.4 context persistence that does not fit the `playback_state` row without a schema change:
 * the expanded id list behind a compact list context id, the context shuffle seed, and the queue
 * row where the current context started. Stored under internal (unregistered, never user-facing)
 * settings keys so it survives process death (R9-03) without a Room migration; see build notes.
 *
 * The row stores only `contextType` + a bounded `contextId` (≤ [PlaybackContext.MAX_CONTEXT_ID_LENGTH]),
 * so play events never copy an expanded list (§14).
 */
class PlaybackContextStore(private val settings: SettingsRepository) {

    private var cachedListKey: String? = null
    private var cachedList: List<Long> = emptyList()
    private var cachedSeed: Long? = null
    private var seedLoaded = false
    private var cachedStartItemId: Long? = null
    private var startLoaded = false

    /** Stores [ids] as the active list context and returns its compact id. */
    suspend fun putList(ids: List<Long>): String {
        val key = PlaybackContext.compactListId(ids)
        cachedListKey = key
        cachedList = ids
        settings.setValue(KEY_LIST, key + SEP + PlaybackContext.encodeList(ids))
        return key
    }

    /** Expanded list for a compact id, or null when this id is not the stored one. */
    suspend fun listFor(compactId: String): List<Long>? {
        if (cachedListKey == compactId) return cachedList
        val raw = settings.observeValue(KEY_LIST).first()
        val sep = raw.indexOf(SEP)
        if (sep <= 0) return null
        val key = raw.substring(0, sep)
        if (key != compactId) return null
        val ids = PlaybackContext.parseList(raw.substring(sep + 1))
        cachedListKey = key
        cachedList = ids
        return ids
    }

    suspend fun seed(): Long? {
        if (!seedLoaded) {
            cachedSeed = settings.observeValue(KEY_SEED).first().toLongOrNull()
            seedLoaded = true
        }
        return cachedSeed
    }

    suspend fun setSeed(seed: Long?) {
        cachedSeed = seed
        seedLoaded = true
        settings.setValue(KEY_SEED, seed?.toString().orEmpty())
    }

    /** Queue row id that started the current context (shuffled auto-continue skips rows from it on). */
    suspend fun contextStartItemId(): Long? {
        if (!startLoaded) {
            cachedStartItemId = settings.observeValue(KEY_START).first().toLongOrNull()
            startLoaded = true
        }
        return cachedStartItemId
    }

    suspend fun setContextStartItemId(id: Long?) {
        cachedStartItemId = id
        startLoaded = true
        settings.setValue(KEY_START, id?.toString().orEmpty())
    }

    companion object {
        const val KEY_LIST = "playback.internal.contextList"
        const val KEY_SEED = "playback.internal.contextShuffleSeed"
        const val KEY_START = "playback.internal.contextStartItemId"
        private const val SEP = '|'
    }
}
