package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

import kotlinx.serialization.Serializable

/** Per-song stem mixer settings (§4/§10). Precedence: Global Profile < Saved Mix < Session Tweaks. */
@Entity(tableName = "saved_mixes")
data class SavedMix(
    @PrimaryKey val songId: Long,
    /** JSON payload: canonicalName -> {gainDb, mute, solo}. */
    val mix: String,
    val masterDb: Float = 0f,
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
data class StemMixRule(
    val gainDb: Float = 0f,
    val mute: Boolean = false,
    val solo: Boolean = false
)
