package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class LyricsSource {
    EMBEDDED,
    LRC,
    ONLINE,
}

/**
 * §4 / §15 lyrics row. [body] is raw LRC or plain text. [offsetMs] is the per-song
 * display offset (positive = lyrics appear later). Priority at resolve time:
 * embedded > sidecar .lrc > online.
 */
@Entity(tableName = "lyrics")
data class Lyrics(
    @PrimaryKey val songId: Long,
    val source: LyricsSource,
    val synced: Boolean,
    val body: String,
    val offsetMs: Long = 0,
)
