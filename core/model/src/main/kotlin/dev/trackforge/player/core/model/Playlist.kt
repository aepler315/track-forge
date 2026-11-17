package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "playlists")
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    /** §4 kind (v13); SMART is DEFERRED (§22.1), every stored row is USER today. */
    val kind: PlaylistKind = PlaylistKind.USER,
)

enum class PlaylistKind { USER, SMART }
