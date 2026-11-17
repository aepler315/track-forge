package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index

/**
 * §4 / §14 rollup row, keyed per (local event date, song) since v13 ([R14-20]). There is no
 * global row: global figures are aggregated at query time so EXCL_STATS and privacy filters
 * apply. Rollups rewrite a date wholesale (delete-then-insert), so re-running is idempotent.
 */
@Entity(
    tableName = "daily_stats",
    primaryKeys = ["dateLocal", "songId"],
    indices = [Index("songId")],
)
data class DailyStat(
    /** ISO local date of the event, "yyyy-MM-dd" (§14 [R14-11]: startedAt shifted by tzOffsetMin). */
    val dateLocal: String,
    val songId: Long,
    val plays: Int,
    val msListened: Long,
    val skips: Int,
    val msInst: Long = 0,
    val msStems: Long = 0,
    val practiceMs: Long = 0,
)
