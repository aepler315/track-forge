package dev.trackforge.player.core.database

import androidx.room.withTransaction
import dev.trackforge.player.core.model.TagBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One-shot v13 startup task (§4 `tag_backups`, M2 plan A1): moves the BLOB rows that
 * [Migration12To13] parked in `tag_backups_legacy` into [TagBackupFiles] and metadata rows, then
 * drops the legacy table. Idempotent and crash-safe per row: the file is written and synced, the
 * metadata row inserted and the legacy row deleted in one transaction, so a crash leaves at worst
 * an orphan file, never a lost backup (§4 [R4-02]). Nothing to do (no legacy table) is one
 * sqlite_master lookup.
 *
 * Started from the database open callback (DatabaseModule) and awaited by the tag editor before
 * it reads a backup, so a restore never races the move.
 */
class TagBackupRelocator(
    private val db: AppDatabase,
    private val files: TagBackupFiles,
) {
    private val mutex = Mutex()

    @Volatile private var done = false

    /** Relocates every legacy row; returns how many moved in this call. */
    suspend fun relocateIfNeeded(): Int {
        if (done) return 0
        return mutex.withLock {
            if (done) return@withLock 0
            val moved = withContext(Dispatchers.IO) { relocate() }
            done = true
            moved
        }
    }

    private suspend fun relocate(): Int {
        val sql = db.openHelper.writableDatabase
        if (!MigrationSupport.tableExists(sql, LEGACY)) return 0
        var moved = 0
        while (true) {
            val batch = sql.query(
                "SELECT l.songId, l.originalTagBlob, l.createdAt, s.rootId, s.relPath, s.fileSize, s.fileMtime " +
                    "FROM `$LEGACY` l LEFT JOIN songs s ON s.id = l.songId ORDER BY l.songId LIMIT $BATCH",
            ).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        add(
                            LegacyRow(
                                songId = c.getLong(0),
                                blob = c.getBlob(1),
                                createdAt = c.getLong(2),
                                rootId = if (c.isNull(3)) null else c.getLong(3),
                                relPath = if (c.isNull(4)) null else c.getString(4),
                                fileSize = if (c.isNull(5)) 0 else c.getLong(5),
                                fileMtime = if (c.isNull(6)) 0 else c.getLong(6),
                            ),
                        )
                    }
                }
            }
            if (batch.isEmpty()) break
            for (row in batch) {
                val written = files.write(row.blob)
                db.withTransaction {
                    db.tagBackupDao().insert(
                        TagBackup(
                            rootId = row.rootId,
                            relPath = row.relPath,
                            fileSize = row.fileSize,
                            fileMtime = row.fileMtime,
                            songId = row.songId,
                            blobPath = written.blobPath,
                            sha256 = written.sha256,
                            sizeBytes = written.sizeBytes,
                            createdAt = row.createdAt,
                        ),
                    )
                    sql.execSQL("DELETE FROM `$LEGACY` WHERE songId = ?", arrayOf<Any?>(row.songId))
                }
                moved++
            }
        }
        sql.execSQL("DROP TABLE IF EXISTS `$LEGACY`")
        return moved
    }

    private class LegacyRow(
        val songId: Long,
        val blob: ByteArray,
        val createdAt: Long,
        val rootId: Long?,
        val relPath: String?,
        val fileSize: Long,
        val fileMtime: Long,
    )

    private companion object {
        const val LEGACY = Migration12To13.LEGACY_TAG_BACKUPS
        const val BATCH = 50
    }
}
