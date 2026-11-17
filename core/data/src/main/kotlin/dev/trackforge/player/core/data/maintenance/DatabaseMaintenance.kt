package dev.trackforge.player.core.data.maintenance

import dev.trackforge.player.core.database.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §19.15 "Verify & vacuum DB" (BN-266): `PRAGMA integrity_check`, then `VACUUM` only when the
 * check reports `ok`. A damaged database is never rewritten; the result text says what was found.
 */
@Singleton
class DatabaseMaintenance @Inject constructor(
    private val database: AppDatabase,
) {
    data class Result(val ok: Boolean, val problems: List<String>, val bytesBefore: Long?, val bytesAfter: Long?) {
        val message: String
            get() = if (!ok) {
                "Integrity check found ${problems.size} problem(s): ${problems.take(3).joinToString("; ")}. " +
                    "The database was not vacuumed."
            } else if (bytesBefore != null && bytesAfter != null) {
                "Database OK. Vacuumed: ${formatBytes(bytesBefore)} → ${formatBytes(bytesAfter)}."
            } else {
                "Database OK. Vacuumed."
            }
    }

    suspend fun verifyAndVacuum(): Result = withContext(Dispatchers.IO) {
        val db = database.openHelper.writableDatabase
        val report = db.query("PRAGMA integrity_check").use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        if (report != listOf("ok")) return@withContext Result(false, report, null, null)
        val file = db.path?.let(::File)?.takeIf { it.isFile }
        val before = file?.let(::footprint)
        // VACUUM cannot run inside a transaction; Room's connection is in autocommit here.
        db.execSQL("VACUUM")
        db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        Result(true, emptyList(), before, file?.let(::footprint))
    }

    private fun footprint(db: File): Long =
        db.length() + File(db.path + "-wal").let { if (it.isFile) it.length() else 0L }

    companion object {
        internal fun formatBytes(bytes: Long): String = when {
            bytes >= 1_048_576 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_048_576.0)
            bytes >= 1_024 -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1_024.0)
            else -> "$bytes B"
        }
    }
}
