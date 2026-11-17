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
    /** §4 `library_health_issues.detail`: bucket-specific JSON, null = none (v13). */
    val detail: String? = null,
    /** §4 epoch ms of the scan that (re)detected the issue (v13; migrated rows copy [createdAt]). */
    val detectedAt: Long = 0,
)
