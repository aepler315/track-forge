package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One ordered playlist entry (§4/§20). `songId` is nullable and the portable identity is always
 * kept — the "m3u8 fidelity for missing files" the plan calls for: an item whose file can't
 * currently be resolved to a [Song] still keeps its place and path rather than being dropped.
 *
 * §4 [R4-01] (v13): [rootId] + [relPath] + [cueTrackNo] is the item's portable identity, derived
 * from `songs` whenever the song resolves (PlaylistRepository). [relPath] is root-relative; rows
 * that never resolved keep the path they were imported or added with, and a null [rootId].
 * [R4-02]: no foreign key, so purging a song never cascades into playlists.
 */
@Entity(
    tableName = "playlist_items",
    indices = [
        Index(value = ["playlistId", "position"]),
        Index(value = ["rootId", "relPath", "cueTrackNo"]),
    ],
)
data class PlaylistItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val songId: Long?,
    val relPath: String,
    val position: Int,
    val rootId: Long? = null,
    val cueTrackNo: Int = 0,
)
