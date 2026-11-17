package dev.trackforge.player.core.model

import androidx.room.Entity

/**
 * §4 `health_ignores`: suppresses one Library Health row across rescans. Keyed by the portable
 * (rootKey, relPath), so an Ignore survives `library_health_issues` regeneration, a re-picked
 * tree (new docUris) and root re-add. [kind] is a [HealthIssueType] name (string, append-only).
 */
@Entity(tableName = "health_ignores", primaryKeys = ["kind", "rootKey", "relPath"])
data class HealthIgnore(
    val kind: String,
    val rootKey: String,
    val relPath: String,
)
