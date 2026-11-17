package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One ordered playlist entry (§4/§20). `songId` is nullable and `relPath` is always kept — this
 * is the "m3u8 fidelity for missing files" the plan calls for: an item whose file can't currently
 * be resolved to a [Song] still keeps its place and path rather than being dropped.
 */
@Entity(tableName = "playlist_items", indices = [Index(value = ["playlistId", "position"])])
data class PlaylistItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val songId: Long?,
    val relPath: String,
    val position: Int,
)
