package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** The matched stems directory for a song (§4/§6); one per song. Individual files are [Stem] rows. */
@Entity(tableName = "stem_sets", indices = [Index("songId"), Index("dirDocUri")])
data class StemSet(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val dirDocUri: String,
    val dirRelPath: String,
    /** §4 [R4-01] portable identity: owning (STEMS) root; [dirRelPath] is relative to it. Null = not resolved yet. */
    val rootId: Long? = null,
    /** §5 [R5-53] set-level alignment offset (v13, populated in M3). */
    val offsetSamples: Long? = null,
    val offsetSource: OffsetSource? = null,
    val offsetConfidence: Float? = null,
)
