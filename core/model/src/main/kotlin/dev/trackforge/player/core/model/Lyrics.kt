package dev.trackforge.player.core.model

import androidx.room.Entity

enum class LyricsSource {
    EMBEDDED,
    LRC,
    ONLINE,
}

/**
 * §4 / §15 lyrics row, one per (songId, source) since v13. [body] is raw LRC or plain text.
 * [offsetMs] is the per-song display offset (positive = lyrics appear later). Precedence at
 * resolve time: a [userSelected] row, then embedded > sidecar .lrc > online. [sourceMtime] is
 * the source file's mtime when the row was read (null = unknown); a change re-evaluates the row.
 */
@Entity(tableName = "lyrics", primaryKeys = ["songId", "source"])
data class Lyrics(
    val songId: Long,
    val source: LyricsSource,
    val synced: Boolean,
    val body: String,
    val offsetMs: Long = 0,
    val userSelected: Boolean = false,
    val sourceMtime: Long? = null,
)
