package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One Library Health finding (§5). Unique per (type, docUri): rescans insert-if-absent, so the
 * user's `ignored` choice survives every subsequent scan; a scan that resolves the underlying
 * problem (orphan gains a main, duplicate stops colliding) deletes the row instead.
 */
@Entity(
    tableName = "library_health_issues",
    indices = [Index(value = ["type", "docUri"], unique = true)],
)
data class LibraryHealthIssue(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: HealthIssueType,
    val docUri: String,
    val relPath: String,
    val rootId: Long,
    /** For DUPLICATE_MAIN: the winning song this file collided with. */
    val songId: Long? = null,
    val ignored: Boolean = false,
    val createdAt: Long = 0,
    /** §4 bucket-specific payload as JSON; null = none. */
    val detail: String? = null,
    /** Epoch ms the finding was last raised. */
    val detectedAt: Long = createdAt,
)
