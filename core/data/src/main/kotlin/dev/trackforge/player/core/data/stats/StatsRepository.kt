package dev.trackforge.player.core.data.stats

import dev.trackforge.player.core.data.browse.LibraryBrowse
import dev.trackforge.player.core.model.DailyStat
import dev.trackforge.player.core.model.PlayEndReason
import dev.trackforge.player.core.model.PlayEvent
import dev.trackforge.player.core.model.VariantMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Everything the playback layer reports when a listen ends (natural end, skip, or queue change). */
data class PlayEventRequest(
    val songId: Long,
    val startedAt: Long,
    val msListened: Long,
    val skippedAtMs: Long? = null,
    val variantMode: VariantMode = VariantMode.MAIN,
    val stemsAltered: Boolean = false,
    val tempoAtPlay: Float = 1f,
    val pitchAtPlay: Float = 0f,
    val outputDeviceKey: String? = null,
    val contextType: String? = null,
    val contextId: String? = null,
    val sessionId: String? = null,
    /** §14 [R14-09] how the load ended; written to `play_events.endReason` (v11). */
    val endReason: PlayEndReason? = null,
    /** §16: incognito/private sessions write no rows at all — enforced here, not by callers remembering. */
    val incognito: Boolean = false,
)

/**
 * §14 stats capture (M2 slice): event writes with the counting rule applied, plus the rollup
 * aggregation dashboards will query. Dashboards/recaps themselves are M4.
 */
interface StatsRepository {
    /** Applies the §14 counting rule and exclusions; silently drops incognito/EXCL_STATS events. */
    suspend fun recordPlayEvent(request: PlayEventRequest)

    /**
     * Rebuilds [date]'s rollup rows from the events whose startedAt falls in
     * [windowStartMs, windowEndMs). Delete-then-insert per date, so re-running is idempotent.
     * The caller (nightly worker) owns the timezone decision by passing the window explicitly.
     */
    suspend fun rollupDay(date: String, windowStartMs: Long, windowEndMs: Long)

    /** Full rollup table — for dashboards/drill-downs only; browse paths use [observePlayCountsBySong]. */
    fun observeDailyStats(): Flow<List<DailyStat>>

    /**
     * songId → lifetime rolled-up plays (§18.2 sort-by-plays). Aggregated in SQL by the default
     * implementation; this fallback body only exists so test fakes need not implement it.
     */
    fun observePlayCountsBySong(): Flow<Map<Long, Int>> = observeDailyStats().map(LibraryBrowse::playCounts)

    fun observeEventsForSong(songId: Long): Flow<List<PlayEvent>>
}
