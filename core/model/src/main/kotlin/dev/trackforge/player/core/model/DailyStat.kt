package dev.trackforge.player.core.model

import androidx.room.Entity

/**
 * Rollup row per (event local date, song) (§4, §14 [R14-20]). There is no global row: totals are
 * summed at query time so folder and privacy filters can apply. A rollup rewrites a date wholesale.
 */
@Entity(tableName = "daily_stats", primaryKeys = ["dateLocal", "songId"])
data class DailyStat(
    /** ISO local date, "yyyy-MM-dd". */
    val dateLocal: String,
    val songId: Long,
    val plays: Int,
    val msListened: Long,
    /** §4 [R4-09]: ended by a skip and not completed. */
    val skips: Int,
    val msInst: Long = 0,
    val msStems: Long = 0,
    val practiceMs: Long = 0,
)
