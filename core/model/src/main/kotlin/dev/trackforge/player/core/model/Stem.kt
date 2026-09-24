package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** One audio file within a [StemSet] (§4/§6). `canonicalName` is resolved via the stem registry's alias list. */
@Entity(tableName = "stems")
data class Stem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val stemSetId: Long,
    val rawName: String,
    val canonicalName: String? = null,
    val docUri: String,
    val durationMs: Long? = null,
    val fileOrder: Int = 0,
)
