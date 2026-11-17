package dev.trackforge.player.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.trackforge.player.core.database.MigrationSupport.addColumnIfMissing
import dev.trackforge.player.core.database.MigrationSupport.tableExists
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.LyricsSource

/**
 * Schema 12 → 13: the whole M2 schema (plan v1.1 §4, M2 build plan package A1). No further
 * migration is planned in M2.
 *
 * - `songs`: `ALTER TABLE ADD COLUMN` only (BN-261 rule): sort tags and derived sort keys,
 *   titleNorm, path-derived fallbacks, tagMaskEffective, art identity, MBIDs/Discogs ID,
 *   discTotal, releaseDate, textEncodingGuessed; plus an index behind every §18.1 sort option
 *   ([R18.10-02]) and the folded-title index ([R7-12]). Rows keep their values; new columns
 *   are NULL/0 until the scanner (M2-B2) and the sort-key worker (M2-B1) write them.
 * - Search ([R7-01]/[R7-02]): `songs_fts` and its Room content-sync triggers are dropped; the
 *   standalone FTS4 `search_index` (unicode61 `remove_diacritics=1`, docid = songs.id) is
 *   created empty and filled at runtime by `SearchIndexMaintainer` (folded, mask-resolved text
 *   cannot be produced in SQL). `songs_resolved` ([R5-43]) is the view it reads.
 * - `folders.effectiveFlags` ([R18.10-03], [R4-03]/[R4-04]): own flags OR any ancestor's
 *   `flags & flagsRecursive`, via WITH RECURSIVE; 0 under INSTRUMENTAL/STEMS roots.
 * - `song_counters` ([R7-12]) and `daily_stats` ([R14-20], rebuilt per (local date, songId), no
 *   global rows) are backfilled from play_events. Skip = effective endReason SKIP and not
 *   completed (a legacy NULL endReason derives from skippedAtMs, [R4.1-08]).
 * - `playlist_items` gains the portable identity ([R4-01]) backfilled from resolving songs.
 * - `lyrics` re-keyed per (songId, source); `tag_backups` rebuilt as file metadata, old BLOB rows
 *   parked in [LEGACY_TAG_BACKUPS] for [TagBackupRelocator] (only when there are any).
 * - variants/stem_sets/stems offsets, variants cueTrackNo/ReplayGain, health detail/detectedAt,
 *   playlists.kind, and the new `recent_hidden` table.
 *
 * Every CREATE statement is the Room-exported text of schemas/.../13.json, so
 * `MigrationTestHelper` validation passes and fresh installs and migrated installs agree.
 */
internal object Migration12To13 : Migration(12, 13) {

    /** Old tag_backups BLOB rows awaiting relocation to files ([TagBackupRelocator]). */
    const val LEGACY_TAG_BACKUPS = "tag_backups_legacy"

    override fun migrate(db: SupportSQLiteDatabase) {
        dropSongsFts(db)
        migrateSongs(db)
        migrateFolders(db)
        migrateVariantsAndStems(db)
        migrateHealth(db)
        migratePlaylists(db)
        migrateLyrics(db)
        migrateTagBackups(db)
        migrateDailyStats(db)
        createSongCounters(db)
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `recent_hidden` (`songId` INTEGER NOT NULL, `hiddenAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`songId`))",
        )
        db.execSQL(
            "CREATE VIRTUAL TABLE IF NOT EXISTS `search_index` USING FTS4(`title` TEXT, `artist` TEXT, " +
                "`albumArtist` TEXT, `album` TEXT, `genre` TEXT, `composer` TEXT, `comment` TEXT, `fileName` TEXT, " +
                "`relPath` TEXT, tokenize=unicode61 `remove_diacritics=1`)",
        )
        db.execSQL("DROP VIEW IF EXISTS `${SongResolved.VIEW_NAME}`")
        db.execSQL("CREATE VIEW `${SongResolved.VIEW_NAME}` AS ${SongResolved.SELECT_SQL}")
    }

    /**
     * Room's contentEntity sync triggers write to `songs_fts` on every songs insert/update/delete;
     * one left behind would fail every song write with "no such table". Room drops them itself in
     * onPreMigrate, but this does not rely on that.
     */
    private fun dropSongsFts(db: SupportSQLiteDatabase) {
        val triggers = db.query(
            "SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'room_fts_content_sync_songs_fts_%'",
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        triggers.forEach { db.execSQL("DROP TRIGGER IF EXISTS `$it`") }
        db.execSQL("DROP TABLE IF EXISTS `songs_fts`")
    }

    private fun migrateSongs(db: SupportSQLiteDatabase) {
        val text = listOf(
            "titleSort", "artistSort", "albumArtistSort", "albumSort",
            "titleSortKey", "artistSortKey", "albumArtistSortKey", "albumSortKey", "titleNorm",
            "pathTitle", "pathArtist", "pathAlbum", "artKey",
            "mbRecordingId", "mbTrackId", "mbReleaseId", "mbReleaseGroupId", "mbArtistId", "discogsReleaseId",
            "releaseDate",
        )
        for (column in text) addColumnIfMissing(db, "songs", column, "TEXT")
        for (column in listOf("pathTrackNo", "artSourceSize", "artSourceMtime", "discTotal")) {
            addColumnIfMissing(db, "songs", column, "INTEGER")
        }
        addColumnIfMissing(db, "songs", "tagMaskEffective", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "songs", "textEncodingGuessed", "INTEGER NOT NULL DEFAULT 0")
        for (column in listOf(
            "titleSortKey", "artistSortKey", "albumArtistSortKey", "albumSortKey", "titleNorm", "artKey",
            "addedAt", "durationMs", "year", "rating",
        )) {
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_$column` ON `songs` (`$column`)")
        }
    }

    private fun migrateFolders(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "folders", "effectiveFlags", "INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_folders_effectiveFlags` ON `folders` (`effectiveFlags`)")
        // Every (folder, strict ancestor) pair. UNION (not UNION ALL) terminates on a parent cycle;
        // a parentId naming no folder simply ends that chain (the join below drops it).
        db.execSQL("DROP TABLE IF EXISTS temp.`m13_folder_ancestors`")
        db.execSQL(
            "CREATE TEMP TABLE `m13_folder_ancestors` AS WITH RECURSIVE anc(folderId, ancestorId) AS (" +
                "SELECT id, parentId FROM folders WHERE parentId IS NOT NULL " +
                "UNION SELECT anc.folderId, p.parentId FROM anc JOIN folders p ON p.id = anc.ancestorId " +
                "WHERE p.parentId IS NOT NULL) SELECT folderId, ancestorId FROM anc",
        )
        // SQLite has no bitwise-OR aggregate: OR together a MAX per flag bit.
        val inherited = FolderFlag.entries.joinToString(" | ") { "MAX(p.flags & p.flagsRecursive & ${it.bit})" }
        // R4-04: flags apply only under MAIN roots. A folder whose root row is missing keeps its
        // flags (fail closed, R4-05), like the Kotlin ancestor walk it materializes.
        db.execSQL(
            "UPDATE folders SET effectiveFlags = CASE " +
                "WHEN rootId IN (SELECT id FROM roots WHERE type != 'MAIN') THEN 0 " +
                "ELSE flags | COALESCE((SELECT $inherited FROM `m13_folder_ancestors` a " +
                "JOIN folders p ON p.id = a.ancestorId WHERE a.folderId = folders.id), 0) END",
        )
        db.execSQL("DROP TABLE temp.`m13_folder_ancestors`")
    }

    private fun migrateVariantsAndStems(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "variants", "cueTrackNo", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "variants", "rgTrackGain", "REAL")
        addColumnIfMissing(db, "variants", "rgTrackPeak", "REAL")
        for (table in listOf("variants", "stem_sets")) {
            addColumnIfMissing(db, table, "offsetSamples", "INTEGER")
            addColumnIfMissing(db, table, "offsetSource", "TEXT")
            addColumnIfMissing(db, table, "offsetConfidence", "REAL")
        }
        addColumnIfMissing(db, "stems", "offsetSamples", "INTEGER")
    }

    private fun migrateHealth(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "library_health_issues", "detail", "TEXT")
        addColumnIfMissing(db, "library_health_issues", "detectedAt", "INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE library_health_issues SET detectedAt = createdAt")
    }

    /**
     * R4-01: an item whose song resolves to a portable identity takes (rootId, relPath,
     * cueTrackNo) from it; before v13 relPath held the bare file name. Unresolvable items keep
     * their stored path and a NULL rootId.
     */
    private fun migratePlaylists(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "playlists", "kind", "TEXT NOT NULL DEFAULT 'USER'")
        addColumnIfMissing(db, "playlist_items", "rootId", "INTEGER")
        addColumnIfMissing(db, "playlist_items", "cueTrackNo", "INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_playlist_items_rootId_relPath_cueTrackNo` " +
                "ON `playlist_items` (`rootId`, `relPath`, `cueTrackNo`)",
        )
        val resolved = "FROM songs s WHERE s.id = playlist_items.songId AND s.rootId IS NOT NULL AND s.relPath IS NOT NULL"
        db.execSQL(
            "UPDATE playlist_items SET " +
                "rootId = (SELECT s.rootId $resolved), " +
                "relPath = (SELECT s.relPath $resolved), " +
                "cueTrackNo = (SELECT s.cueTrackNo $resolved) " +
                "WHERE songId IS NOT NULL AND EXISTS (SELECT 1 $resolved)",
        )
    }

    /** §4 lyrics: one row per (songId, source); existing rows keep their source. */
    private fun migrateLyrics(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `lyrics` RENAME TO `m13_lyrics_old`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `lyrics` (`songId` INTEGER NOT NULL, `source` TEXT NOT NULL, " +
                "`synced` INTEGER NOT NULL, `body` TEXT NOT NULL, `offsetMs` INTEGER NOT NULL, " +
                "`userSelected` INTEGER NOT NULL, `sourceMtime` INTEGER, PRIMARY KEY(`songId`, `source`))",
        )
        val known = MigrationSupport.sqlNames(LyricsSource.entries)
        db.execSQL(
            "INSERT OR IGNORE INTO `lyrics` (songId, source, synced, body, offsetMs, userSelected, sourceMtime) " +
                "SELECT songId, CASE WHEN source IN ($known) THEN source ELSE '${LyricsSource.ONLINE.name}' END, " +
                "synced, body, offsetMs, 0, NULL FROM `m13_lyrics_old`",
        )
        db.execSQL("DROP TABLE `m13_lyrics_old`")
    }

    /**
     * §4 tag_backups: metadata rows; the blob becomes a file. Writing files is not a SQL job, so
     * existing BLOB rows wait in [LEGACY_TAG_BACKUPS] for the one-shot [TagBackupRelocator]. With
     * no rows the old table is simply replaced.
     */
    private fun migrateTagBackups(db: SupportSQLiteDatabase) {
        val hasRows = tableExists(db, "tag_backups") &&
            db.query("SELECT 1 FROM tag_backups LIMIT 1").use { it.moveToFirst() }
        if (hasRows) {
            db.execSQL("DROP TABLE IF EXISTS `$LEGACY_TAG_BACKUPS`")
            db.execSQL("ALTER TABLE `tag_backups` RENAME TO `$LEGACY_TAG_BACKUPS`")
        } else {
            db.execSQL("DROP TABLE IF EXISTS `tag_backups`")
        }
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `tag_backups` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`rootId` INTEGER, `relPath` TEXT, `fileSize` INTEGER NOT NULL, `fileMtime` INTEGER NOT NULL, " +
                "`songId` INTEGER, `blobPath` TEXT NOT NULL, `sha256` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, " +
                "`createdAt` INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tag_backups_songId` ON `tag_backups` (`songId`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tag_backups_rootId_relPath` ON `tag_backups` (`rootId`, `relPath`)",
        )
    }

    /**
     * §14 [R14-20]: per (event local date, songId), no global NULL-songId rows. Refilled from
     * play_events by SQL aggregation; the local date is startedAt shifted by the event's own
     * tzOffsetMin ([R14-11]).
     */
    private fun migrateDailyStats(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS `daily_stats`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `daily_stats` (`dateLocal` TEXT NOT NULL, `songId` INTEGER NOT NULL, " +
                "`plays` INTEGER NOT NULL, `msListened` INTEGER NOT NULL, `skips` INTEGER NOT NULL, " +
                "`msInst` INTEGER NOT NULL, `msStems` INTEGER NOT NULL, `practiceMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`dateLocal`, `songId`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_daily_stats_songId` ON `daily_stats` (`songId`)")
        db.execSQL(
            "INSERT INTO daily_stats (dateLocal, songId, plays, msListened, skips, msInst, msStems, practiceMs) " +
                "SELECT $LOCAL_DATE AS d, songId, SUM(CASE WHEN completed = 1 THEN 1 ELSE 0 END), " +
                "SUM(msListened), SUM(CASE WHEN $IS_SKIP THEN 1 ELSE 0 END), SUM(msInst), SUM(msStems), " +
                "SUM(practiceMs) FROM play_events GROUP BY d, songId",
        )
    }

    /** §4 / [R7-12]; first/last played span every listen event of the song. */
    private fun createSongCounters(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `song_counters` (`songId` INTEGER NOT NULL, `playCount` INTEGER NOT NULL, " +
                "`skipCount` INTEGER NOT NULL, `firstPlayedAt` INTEGER, `lastPlayedAt` INTEGER, PRIMARY KEY(`songId`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_song_counters_playCount` ON `song_counters` (`playCount`)")
        db.execSQL(
            "INSERT OR REPLACE INTO song_counters (songId, playCount, skipCount, firstPlayedAt, lastPlayedAt) " +
                "SELECT songId, SUM(CASE WHEN completed = 1 THEN 1 ELSE 0 END), " +
                "SUM(CASE WHEN $IS_SKIP THEN 1 ELSE 0 END), MIN(startedAt), MAX(startedAt) " +
                "FROM play_events GROUP BY songId",
        )
    }

    /** §14 [R14-11] event local date: startedAt (ms) shifted by the row's tzOffsetMin. */
    private const val LOCAL_DATE = "date((startedAt / 1000) + tzOffsetMin * 60, 'unixepoch')"

    /** §4 [R4-09] analytics skip; a legacy NULL endReason derives from skippedAtMs ([R4.1-08]). */
    private const val IS_SKIP =
        "completed = 0 AND COALESCE(endReason, CASE WHEN skippedAtMs IS NOT NULL THEN 'SKIP' ELSE 'NATURAL' END) = 'SKIP'"
}
