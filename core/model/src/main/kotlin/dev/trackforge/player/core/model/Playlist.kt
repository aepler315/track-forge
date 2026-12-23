package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** §4 `playlists.kind`. SMART is deferred (§22.1); Favorites and Recently played are queries, not rows. */
enum class PlaylistKind {
    USER,
    SMART,
}

@Entity(tableName = "playlists")
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val kind: PlaylistKind = PlaylistKind.USER,
)
