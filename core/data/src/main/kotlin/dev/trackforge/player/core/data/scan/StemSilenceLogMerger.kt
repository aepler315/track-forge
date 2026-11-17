package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.model.StemSilenceEntry
import dev.trackforge.player.core.model.StemSilenceLog

/**
 * §6 stem silence audit: merges a fresh scan into the log already stored under a STEMS root
 * instead of overwriting it, so user-maintained fields survive re-scans.
 *
 * Per `relPath` (case-insensitive):
 * - measurements (size, duration, lead/trail, active, savings, docUri) come from the fresh scan;
 * - user fields are kept: `notes`, a `trimmed` status, and an `ignored` status the user set on
 *   an entry that had reclaimable savings (an automatic `ignored` means "no savings" and is
 *   recomputed);
 * - an old entry absent from the fresh scan is kept (with its last measurement) only while its
 *   file still exists and it carries user state, e.g. a file the user trimmed now measures no
 *   silence but stays listed as `trimmed`; otherwise it is dropped;
 * - entries whose file no longer exists are dropped;
 * - when nothing was audited under the root this run (no stem set matched it, e.g. a root
 *   membership miss or a revoked grant), the existing log is kept unchanged: an empty run is
 *   no evidence that any file is gone, and merging it would wipe every note and status.
 */
object StemSilenceLogMerger {
    const val STATUS_CANDIDATE = "candidate"
    const val STATUS_IGNORED = "ignored"
    const val STATUS_TRIMMED = "trimmed"

    /**
     * @param existingFiles relPaths of every stem file that exists under the root this run
     *   (audited files, with or without silence).
     */
    fun merge(existing: StemSilenceLog?, fresh: StemSilenceLog, existingFiles: Set<String>): StemSilenceLog {
        if (existing == null) return fresh
        if (existingFiles.isEmpty() && fresh.entries.isEmpty()) return existing
        val present = existingFiles.mapTo(HashSet()) { it.lowercase() }
        val freshKeys = fresh.entries.mapTo(HashSet()) { it.relPath.lowercase() }
        val previous = existing.entries.associateBy { it.relPath.lowercase() }

        val updated = fresh.entries.map { entry ->
            val old = previous[entry.relPath.lowercase()] ?: return@map entry
            entry.copy(
                status = keptStatus(old) ?: entry.status,
                notes = old.notes ?: entry.notes,
            )
        }
        val retained = existing.entries.filter { old ->
            val key = old.relPath.lowercase()
            key !in freshKeys && key in present && hasUserState(old)
        }
        return fresh.copy(entries = (updated + retained).sortedByDescending { it.estimatedSavingsBytes })
    }

    /** The old status when it was a user decision, else null (recompute). */
    private fun keptStatus(old: StemSilenceEntry): String? = when (old.status) {
        STATUS_TRIMMED -> STATUS_TRIMMED
        STATUS_IGNORED -> STATUS_IGNORED.takeIf { old.estimatedSavingsBytes > 0 }
        else -> null
    }

    private fun hasUserState(old: StemSilenceEntry): Boolean =
        keptStatus(old) != null || !old.notes.isNullOrBlank()
}
