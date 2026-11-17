package dev.trackforge.player.core.data.health

import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LibraryHealthIssue

/** §5 Library Health bucket order and titles. Missing files are a separate derived list. */
object LibraryHealth {

    val ISSUE_ORDER: List<HealthIssueType> = listOf(
        HealthIssueType.ORPHAN_INSTRUMENTAL,
        HealthIssueType.ORPHAN_STEM_SET,
        HealthIssueType.UNMATCHED_STEM_FILE,
        HealthIssueType.DUPLICATE_MAIN,
        HealthIssueType.BROKEN_CUE,
        HealthIssueType.DECODE_FAILURE,
        HealthIssueType.RELINK_CANDIDATE,
    )

    fun title(type: HealthIssueType): String = when (type) {
        HealthIssueType.ORPHAN_INSTRUMENTAL -> "Orphan instrumentals"
        HealthIssueType.ORPHAN_STEM_SET -> "Orphan stem sets"
        HealthIssueType.UNMATCHED_STEM_FILE -> "Unmatched stem files"
        HealthIssueType.DUPLICATE_MAIN -> "Duplicate mains"
        HealthIssueType.BROKEN_CUE -> "Broken cues"
        HealthIssueType.DECODE_FAILURE -> "Decode failures"
        HealthIssueType.RELINK_CANDIDATE -> "Relink candidates"
    }

    fun canRebind(type: HealthIssueType): Boolean = when (type) {
        HealthIssueType.ORPHAN_INSTRUMENTAL, HealthIssueType.ORPHAN_STEM_SET -> true
        else -> false
    }

    fun buckets(issues: List<LibraryHealthIssue>): List<Pair<HealthIssueType, List<LibraryHealthIssue>>> {
        val grouped = issues.groupBy { it.type }
        return ISSUE_ORDER.mapNotNull { type ->
            val rows = grouped[type].orEmpty()
            if (rows.isEmpty()) null else type to rows
        }
    }
}
