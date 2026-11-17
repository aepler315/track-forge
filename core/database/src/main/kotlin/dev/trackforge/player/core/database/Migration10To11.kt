package dev.trackforge.player.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.trackforge.player.core.database.MigrationSupport.addColumnIfMissing
import dev.trackforge.player.core.model.CompilationMode
import dev.trackforge.player.core.model.RatingSource
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.TagMaskJson
import dev.trackforge.player.core.model.TagValueField
import java.util.TimeZone
import java.util.UUID

/**
 * Schema 10 → 11 (plan v1.1 §4 / §4.1 [R4.1-08]; BN-045, BN-066, BN-067, BN-069). Together with
 * 9 → 10 this covers the identity/rules/ratings/events part of the R4.1-08 list:
 *  - `songs.excluded` (§5 [R5-19]), `songs.ratingSource` seeded rating > 0 → USER else TAG,
 *    `songs.ratingUpdatedAt`;
 *  - `roots.removed` (§5 [R5-21] Remove vs. disable);
 *  - `variants`/`stems` `fileSize`/`fileMtime` (§5 [R5-10] quick diff), NULL = not recorded;
 *  - `play_events` Decision #13 fields: a generated UNIQUE `eventUuid` per legacy row,
 *    `tzOffsetMin` (device zone at `startedAt`, the best available guess), and NULL
 *    `msListenedSource`/`endReason` (consumers derive them, [PlayEvent.effectiveEndReason]);
 *  - new tables `folder_rules` (copied from `folders`, AUTO → NULL, default-only rows skipped),
 *    `song_tag_values` (single-element lists from the scalar columns), `variant_overrides`,
 *    `health_ignores` (copied from ignored `library_health_issues` rows);
 *  - legacy cue normKeys `<src>/cue/N` rewritten to the §5 [R5-36] form `<src>#NN`.
 *
 * Like 9 → 10, only `ALTER TABLE ADD COLUMN` touches existing tables: `songs` carries the FTS
 * content-sync triggers and must never be rebuilt.
 */
internal object Migration10To11 : Migration(10, 11) {

    private val LEGACY_CUE_KEY = Regex("^(.*)/cue/(\\d+)$")

    override fun migrate(db: SupportSQLiteDatabase) {
        addColumns(db)
        db.execSQL(
            "UPDATE songs SET ratingSource = CASE WHEN rating > 0 THEN '${RatingSource.USER.name}' " +
                "ELSE '${RatingSource.TAG.name}' END",
        )
        backfillPlayEvents(db)
        createTables(db)
        copyFolderRules(db)
        backfillTagValues(db)
        copyHealthIgnores(db)
        rewriteLegacyCueKeys(db)
    }

    private fun addColumns(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "roots", "removed", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "songs", "excluded", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "songs", "ratingSource", "TEXT NOT NULL DEFAULT '${RatingSource.TAG.name}'")
        addColumnIfMissing(db, "songs", "ratingUpdatedAt", "INTEGER")
        for (table in listOf("variants", "stems")) {
            addColumnIfMissing(db, table, "fileSize", "INTEGER")
            addColumnIfMissing(db, table, "fileMtime", "INTEGER")
        }
        addColumnIfMissing(db, "play_events", "eventUuid", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "play_events", "tzOffsetMin", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "play_events", "msListenedSource", "INTEGER")
        addColumnIfMissing(db, "play_events", "msInst", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "play_events", "msStems", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "play_events", "endReason", "TEXT")
        addColumnIfMissing(db, "play_events", "practice", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "play_events", "practiceMs", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "play_events", "practiceTempoAvg", "REAL")
    }

    /** Stable eventUuids before the UNIQUE index is built (Decision #4 restore key). */
    private fun backfillPlayEvents(db: SupportSQLiteDatabase) {
        val zone = TimeZone.getDefault()
        val rows = mutableListOf<Pair<Long, Long>>()
        db.query("SELECT id, startedAt FROM play_events WHERE eventUuid = '' OR eventUuid IS NULL").use { c ->
            while (c.moveToNext()) rows += c.getLong(0) to c.getLong(1)
        }
        for ((id, startedAt) in rows) {
            db.execSQL(
                "UPDATE play_events SET eventUuid = ?, tzOffsetMin = ? WHERE id = ?",
                arrayOf<Any>(UUID.randomUUID().toString(), zone.getOffset(startedAt) / 60_000, id),
            )
        }
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_play_events_eventUuid` ON `play_events` (`eventUuid`)",
        )
    }

    private fun createTables(db: SupportSQLiteDatabase) {
        // Exact DDL from schemas/.../11.json.
        listOf(
            "CREATE TABLE IF NOT EXISTS `folder_rules` (`rootKey` TEXT NOT NULL, `relPath` TEXT NOT NULL, " +
                "`flags` INTEGER NOT NULL, `flagsRecursive` INTEGER NOT NULL, `tagMask` TEXT, " +
                "`compilationMode` TEXT, PRIMARY KEY(`rootKey`, `relPath`))",
            "CREATE TABLE IF NOT EXISTS `song_tag_values` (`songId` INTEGER NOT NULL, `field` TEXT NOT NULL, " +
                "`ordinal` INTEGER NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`songId`, `field`, `ordinal`))",
            "CREATE INDEX IF NOT EXISTS `index_song_tag_values_field_value` ON `song_tag_values` (`field`, `value`)",
            "CREATE TABLE IF NOT EXISTS `variant_overrides` (`kind` TEXT NOT NULL, `rootKey` TEXT NOT NULL, " +
                "`orphanRelPath` TEXT NOT NULL, `targetRootKey` TEXT, `targetRelPath` TEXT, " +
                "`targetCueTrackNo` INTEGER, PRIMARY KEY(`kind`, `rootKey`, `orphanRelPath`))",
            "CREATE TABLE IF NOT EXISTS `health_ignores` (`kind` TEXT NOT NULL, `rootKey` TEXT NOT NULL, " +
                "`relPath` TEXT NOT NULL, PRIMARY KEY(`kind`, `rootKey`, `relPath`))",
        ).forEach(db::execSQL)
    }

    /**
     * R4.1-08: folder flags/tagMask/compilationMode → `folder_rules` keyed by the root's rootKey.
     * Roots without a rootKey (never keyed) and folders carrying only defaults get no rule row.
     */
    private fun copyFolderRules(db: SupportSQLiteDatabase) {
        val inserts = mutableListOf<Array<Any?>>()
        db.query(
            "SELECT r.rootKey, f.relPath, f.flags, f.flagsRecursive, f.disabledTagFields, f.compilationMode " +
                "FROM folders f JOIN roots r ON f.rootId = r.id WHERE r.rootKey IS NOT NULL",
        ).use { c ->
            while (c.moveToNext()) {
                val flags = c.getInt(2)
                val recursive = c.getInt(3)
                val disabled = (c.getString(4) ?: "").split(',')
                    .mapNotNull { name -> TagMaskField.entries.firstOrNull { it.name == name.trim() } }
                    .toSet()
                val mode = c.getString(5)?.takeIf { it != CompilationMode.AUTO.name }
                    ?.takeIf { name -> CompilationMode.entries.any { it.name == name } }
                val tagMask = TagMaskJson.encode(disabled)
                if (flags == 0 && recursive == 0 && tagMask == null && mode == null) continue
                inserts += arrayOf(c.getString(0), c.getString(1), flags, recursive, tagMask, mode)
            }
        }
        for (row in inserts) {
            db.execSQL(
                "INSERT OR REPLACE INTO folder_rules (rootKey, relPath, flags, flagsRecursive, tagMask, compilationMode) " +
                    "VALUES (?, ?, ?, ?, ?, ?)",
                row,
            )
        }
    }

    /** §5 [R5-28]: single-element lists from the scalar display columns (pre-PropertyMap). */
    private fun backfillTagValues(db: SupportSQLiteDatabase) {
        mapOf(
            TagValueField.ARTIST to "artist",
            TagValueField.ALBUM_ARTIST to "albumArtist",
            TagValueField.GENRE to "genre",
            TagValueField.COMPOSER to "composer",
        ).forEach { (field, column) ->
            db.execSQL(
                "INSERT OR IGNORE INTO song_tag_values (songId, field, ordinal, value) " +
                    "SELECT id, '${field.name}', 0, `$column` FROM songs " +
                    "WHERE `$column` IS NOT NULL AND TRIM(`$column`) != ''",
            )
        }
    }

    /** Existing Ignores survive as path-keyed `health_ignores` rows (§4). */
    private fun copyHealthIgnores(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT OR IGNORE INTO health_ignores (kind, rootKey, relPath) " +
                "SELECT h.type, r.rootKey, h.relPath FROM library_health_issues h " +
                "JOIN roots r ON h.rootId = r.id WHERE h.ignored = 1 AND r.rootKey IS NOT NULL",
        )
    }

    /**
     * §4.1 [R4.1-08] / §5 [R5-36]: `<src>/cue/N` → `<src>#NN` (two-digit, zero-padded). Only cue
     * children: an ordinary file under a folder named `cue` (`…/cue/1.flac` → normKey `…/cue/1`)
     * has the same shape and must keep its key, or its variant/stem matching breaks.
     */
    private fun rewriteLegacyCueKeys(db: SupportSQLiteDatabase) {
        val updates = mutableListOf<Array<Any>>()
        db.query("SELECT id, normKey FROM songs WHERE isCueChild = 1 AND normKey LIKE '%/cue/%'").use { c ->
            while (c.moveToNext()) {
                val newKey = legacyCueKeyToCurrent(c.getString(1)) ?: continue
                updates += arrayOf(newKey, c.getLong(0))
            }
        }
        updates.forEach { db.execSQL("UPDATE songs SET normKey = ? WHERE id = ?", it) }
    }

    /** Null when [normKey] is not a legacy cue key. */
    internal fun legacyCueKeyToCurrent(normKey: String): String? {
        val match = LEGACY_CUE_KEY.matchEntire(normKey) ?: return null
        val (source, track) = match.destructured
        val trackNo = track.toIntOrNull() ?: return null
        return source + "#" + trackNo.toString().padStart(2, '0')
    }
}
