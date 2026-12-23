package dev.trackforge.player.core.model

import androidx.room.Entity

enum class LyricsSource {
    EMBEDDED,
    LRC,
    ONLINE,
}

/**
 * §4 / §15 lyrics row, one per (song, source). [body] is raw LRC or plain text. [offsetMs] is the
 * display offset (positive = lyrics appear later). The row shown is the [userSelected] one, else
 * embedded > sidecar .lrc > online.
 */
@Entity(tableName = "lyrics", primaryKeys = ["songId", "source"])
data class Lyrics(
    val songId: Long,
    val source: LyricsSource,
    val synced: Boolean,
    val body: String,
    val offsetMs: Long = 0,
    /** §15 [R15-11]: this source was picked over the others for the song. */
    val userSelected: Boolean = false,
    /** Mtime of the file the body came from, for re-evaluation; null = not recorded or no file. */
    val sourceMtime: Long? = null,
)
