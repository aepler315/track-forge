package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One listening event (§4/§14). `completed` is computed at write time from the §14 counting rule
 * (≥50% listened OR ≥4 min, both user-editable). Private/incognito sessions write no rows at all
 * — that exclusion happens in the repository, so a row existing implies a countable session.
 */
@Entity(
    tableName = "play_events",
    indices = [Index(value = ["songId", "startedAt"]), Index("startedAt")],
)
data class PlayEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val startedAt: Long,
    val msListened: Long,
    val completed: Boolean,
    /** Playback position when the user skipped away; null = no skip (natural end or pause-out). */
    val skippedAtMs: Long? = null,
    val variantMode: VariantMode = VariantMode.MAIN,
    val stemsAltered: Boolean = false,
    val tempoAtPlay: Float = 1f,
    val pitchAtPlay: Float = 0f,
    val outputDeviceKey: String? = null,
    val contextType: String? = null,
    val contextId: String? = null,
    val sessionId: String? = null,
)
