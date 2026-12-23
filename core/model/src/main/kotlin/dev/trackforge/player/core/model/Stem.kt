package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One audio file within a [StemSet] (§4/§6). `canonicalName` is resolved via the stem registry's alias list. */
@Entity(tableName = "stems", indices = [Index("stemSetId")])
data class Stem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val stemSetId: Long,
    val rawName: String,
    val canonicalName: String? = null,
    val docUri: String,
    val durationMs: Long? = null,
    val fileOrder: Int = 0,
    /** §4 [R4-01] root-relative path of this stem file (the set's root); [docUri] is a cache. Null = not resolved yet. */
    val relPath: String? = null,
    /** §5 [R5-10] quick-diff identity at the last tag read; null = not recorded (pre-v11 row). */
    val fileSize: Long? = null,
    val fileMtime: Long? = null,
    /** §6 per-stem offset in samples, written only by a manual nudge or an atomic lead-trim; null = none. */
    val offsetSamples: Long? = null,
)
