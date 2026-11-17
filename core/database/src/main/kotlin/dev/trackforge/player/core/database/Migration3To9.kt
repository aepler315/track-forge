package dev.trackforge.player.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.trackforge.player.core.database.MigrationSupport.addColumnIfMissing
import dev.trackforge.player.core.database.MigrationSupport.coerceEnum
import dev.trackforge.player.core.database.MigrationSupport.deleteUnknownEnum
import dev.trackforge.player.core.model.CompilationMode
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LyricsSource
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.VariantMode
import dev.trackforge.player.core.model.VariantStatus
import dev.trackforge.player.core.model.VariantType

/**
 * Historical schema 3 → 9 (gap `db-historical-migration-3-to-9`, plan v1.1 §4.1 [R4.1-10]).
 *
 * Two unexported dev builds both declared `version = 3` with different shapes (reconstructed
 * from git: 8a1632a, and af9c66b which added `saved_mixes` + `playback_state.variantMode`;
 * `schemas/.../3.json` is af9c66b, the 8a1632a shape is a test fixture). Everything between
 * v3 and v9 was additive, so this migration is written to work on either shape:
 *  - missing tables are created with the exact v9 DDL (`CREATE TABLE IF NOT EXISTS`);
 *  - every added column is guarded by `PRAGMA table_info` and added `NOT NULL DEFAULT` the
 *    entity's Kotlin default;
 *  - every enum-string column is validated against the live enums (regenerable rows with an
 *    unknown value are deleted, user rows are coerced to a safe default) because the
 *    converters decode with `valueOf` and would otherwise crash on read.
 *
 * The stem registry and the Drumless profile are NOT seeded here: `onCreate` doesn't run on
 * upgrade, but `FolderScanner.scanAll` seeds an empty registry and
 * `DefaultLibraryRepository.observeStemProfiles` seeds empty profiles, both idempotently.
 */
internal object Migration3To9 : Migration(3, 9) {

    override fun migrate(db: SupportSQLiteDatabase) {
        createMissingTables(db)
        addMissingColumns(db)
        validateEnums(db)
    }

    private fun createMissingTables(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `saved_mixes` (`songId` INTEGER NOT NULL, `mix` TEXT NOT NULL, " +
                "`masterDb` REAL NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`songId`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `stem_profiles` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`name` TEXT NOT NULL, `rules` TEXT NOT NULL, `absentBehavior` TEXT NOT NULL, " +
                "`builtIn` INTEGER NOT NULL)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `tag_backups` (`songId` INTEGER NOT NULL, " +
                "`originalTagBlob` BLOB NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`songId`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `lyrics` (`songId` INTEGER NOT NULL, `source` TEXT NOT NULL, " +
                "`synced` INTEGER NOT NULL, `body` TEXT NOT NULL, `offsetMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`songId`))",
        )
    }

    private fun addMissingColumns(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "playback_state", "variantMode", "TEXT NOT NULL DEFAULT '${VariantMode.MAIN.name}'")
        addColumnIfMissing(db, "playback_state", "contextType", "TEXT")
        addColumnIfMissing(db, "playback_state", "contextId", "TEXT")

        addColumnIfMissing(db, "practice_loops", "playCount", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "practice_loops", "colorArgb", "INTEGER NOT NULL DEFAULT ${PracticeLoop.DEFAULT_COLOR}")
        addColumnIfMissing(db, "practice_markers", "colorArgb", "INTEGER NOT NULL DEFAULT ${PracticeLoop.DEFAULT_COLOR}")

        addColumnIfMissing(db, "practice_state", "bpm", "REAL NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "practice_state", "timeSigNum", "INTEGER NOT NULL DEFAULT 4")
        addColumnIfMissing(db, "practice_state", "timeSigDen", "INTEGER NOT NULL DEFAULT 4")
        addColumnIfMissing(db, "practice_state", "downbeatOffsetMs", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "practice_state", "trimDb", "REAL NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "practice_state", "notes", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "practice_state", "channelIso", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "practice_state", "metronomeOn", "INTEGER NOT NULL DEFAULT 0")
    }

    private fun validateEnums(db: SupportSQLiteDatabase) {
        // A root of unknown type is kept (it holds the user's tree grant) but disabled so it
        // can't be scanned under the wrong role until the user retypes it.
        db.execSQL(
            "UPDATE roots SET type = '${RootType.MAIN.name}', enabled = 0 " +
                "WHERE type NOT IN (${MigrationSupport.sqlNames(RootType.entries)})",
        )
        deleteUnknownEnum(db, "variants", "type", VariantType.entries) // regenerated by the scan
        coerceEnum(db, "variants", "status", VariantStatus.entries, VariantStatus.OK)
        coerceEnum(db, "folders", "compilationMode", CompilationMode.entries, CompilationMode.AUTO)
        coerceEnum(db, "queue_items", "source", QueueItemSource.entries, QueueItemSource.APPEND)
        coerceEnum(db, "playback_state", "shuffleMode", ShuffleMode.entries, ShuffleMode.OFF)
        coerceEnum(db, "playback_state", "repeatMode", RepeatMode.entries, RepeatMode.OFF)
        coerceEnum(db, "playback_state", "variantMode", VariantMode.entries, VariantMode.MAIN)
        coerceEnum(db, "play_events", "variantMode", VariantMode.entries, VariantMode.MAIN)
        coerceEnum(db, "lyrics", "source", LyricsSource.entries, LyricsSource.LRC)
        deleteUnknownEnum(db, "library_health_issues", "type", HealthIssueType.entries) // regenerated by the scan
        cleanTagMasks(db)
    }

    /** `folders.disabledTagFields` is a comma list of [TagMaskField] names: drop unknown tokens. */
    private fun cleanTagMasks(db: SupportSQLiteDatabase) {
        val valid = TagMaskField.entries.map { it.name }.toSet()
        val fixes = mutableListOf<Pair<Long, String>>()
        db.query("SELECT id, disabledTagFields FROM folders WHERE disabledTagFields != ''").use { cursor ->
            while (cursor.moveToNext()) {
                val raw = cursor.getString(1) ?: ""
                val kept = raw.split(',').map { it.trim() }.filter { it in valid }.joinToString(",")
                if (kept != raw) fixes += cursor.getLong(0) to kept
            }
        }
        fixes.forEach { (id, kept) ->
            db.execSQL("UPDATE folders SET disabledTagFields = ? WHERE id = ?", arrayOf<Any>(kept, id))
        }
    }
}
