package dev.trackforge.player.core.model

import androidx.room.Entity

/** A matched non-stem variant of a song (§4/§6), e.g. its instrumental. */
@Entity(tableName = "variants", primaryKeys = ["songId", "type"])
data class Variant(
    val songId: Long,
    val type: VariantType,
    val docUri: String,
    val codec: String? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val durationMs: Long? = null,
    val status: VariantStatus = VariantStatus.OK,
)
