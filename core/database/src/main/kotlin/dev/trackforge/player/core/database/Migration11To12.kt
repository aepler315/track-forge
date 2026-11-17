package dev.trackforge.player.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.trackforge.player.core.database.MigrationSupport.addColumnIfMissing

/**
 * Schema 11 → 12 (plan v1.1 §4 `songs.tagBpm`, §11 [R11-28]; BN-261): the scanned BPM tag,
 * nullable. Existing rows stay NULL until a scan re-reads their tags (a full rescan, or the next
 * quick scan that sees the file changed).
 *
 * Like 9 → 10 and 10 → 11, only `ALTER TABLE ADD COLUMN`: `songs` carries the FTS content-sync
 * triggers and must never be rebuilt.
 */
internal object Migration11To12 : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "songs", "tagBpm", "REAL")
    }
}
