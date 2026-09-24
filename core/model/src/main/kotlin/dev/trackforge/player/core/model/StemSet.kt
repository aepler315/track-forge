package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** The matched stems directory for a song (§4/§6); one per song. Individual files are [Stem] rows. */
@Entity(tableName = "stem_sets")
data class StemSet(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val dirDocUri: String,
    val dirRelPath: String,
)
