package dev.trackforge.player.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.trackforge.player.core.database.MigrationSupport.addColumnIfMissing
import dev.trackforge.player.core.database.dao.COUNTERS_FROM_EVENTS
import dev.trackforge.player.core.database.dao.EVENT_IS_SKIP
import dev.trackforge.player.core.model.EffectiveFlags
import dev.trackforge.player.core.model.PlaylistKind

/**
 * Schema 12 → 13 (plan v1.1 §4, §4.1 [R4.1-08]; BN-400): the whole M2 schema.
 *  - `songs_fts` and its triggers go; the standalone `search_index` (§7 [R7-01], [R7-02]) starts
 *    empty, because its text is folded in Kotlin. `SearchIndexMaintainer` fills it on first use.
 *  - `songs` gains sort, path-derived, art and provider columns with their indexes; the
 *    `songs_resolved` view picks between raw and derived tags.
 *  - `folders.effectiveFlags`, `song_counters` and `daily_stats` are computed from existing rows.
 *    The old `daily_stats` rows are dropped: `play_events` is never purged and holds them all.
 *  - `playlist_items` get the portable identity of the song they point at ([R4-01]).
 *  - `lyrics` is re-keyed per (songId, source), keeping every row.
 *  - `tag_backups` becomes metadata over files. A migration should not write files, so the old
 *    table is kept as [LEGACY_TAG_BACKUPS] until `TagBackupStore` has moved every blob.
 */
object Migration12To13 : Migration(12, 13) {

    /** The v12 `tag_backups` (songId, originalTagBlob, createdAt), outside Room's schema. */
    const val LEGACY_TAG_BACKUPS = "tag_backups_legacy"

    override fun migrate(db: SupportSQLiteDatabase) {
        dropSongsFts(db)
        addSongColumns(db)
        addOtherColumns(db)
        backfillEffectiveFlags(db)
        backfillPlaylistIdentity(db)
        rekeyLyrics(db)
        rebuildTagBackups(db)
        rebuildStats(db)
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `recent_hidden` (`songId` INTEGER NOT NULL, `hiddenAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`songId`))",
        )
        db.execSQL(
            "CREATE VIRTUAL TABLE IF NOT EXISTS `search_index` USING FTS4(`title` TEXT NOT NULL, " +
                "`artist` TEXT NOT NULL, `albumArtist` TEXT NOT NULL, `album` TEXT NOT NULL, `genre` TEXT NOT NULL, " +
                "`composer` TEXT NOT NULL, `comment` TEXT NOT NULL, `fileName` TEXT NOT NULL, `relPath` TEXT NOT NULL, " +
                "tokenize=unicode61 `remove_diacritics=1`)",
        )
        // Room compares the stored view SQL with exactly this text.
        db.execSQL("CREATE VIEW `songs_resolved` AS $SONGS_RESOLVED_SQL")
    }

    private fun dropSongsFts(db: SupportSQLiteDatabase) {
        for (trigger in listOf("BEFORE_UPDATE", "BEFORE_DELETE", "AFTER_UPDATE", "AFTER_INSERT")) {
            db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_songs_fts_$trigger`")
        }
        db.execSQL("DROP TABLE IF EXISTS `songs_fts`")
    }

    private fun addSongColumns(db: SupportSQLiteDatabase) {
        for (column in listOf(
            "titleSort", "artistSort", "albumArtistSort", "albumSort",
            "titleSortKey", "artistSortKey", "albumArtistSortKey", "albumSortKey", "titleNorm",
            "pathTitle", "pathArtist", "pathAlbum", "artKey",
            "mbRecordingId", "mbTrackId", "mbReleaseId", "mbReleaseGroupId", "mbArtistId", "discogsReleaseId",
            "releaseDate",
        )) {
            addColumnIfMissing(db, "songs", column, "TEXT")
        }
        for (column in listOf("pathTrackNo", "artSourceSize", "artSourceMtime", "discTotal")) {
            addColumnIfMissing(db, "songs", column, "INTEGER")
        }
        addColumnIfMissing(db, "songs", "tagMaskEffective", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "songs", "textEncodingGuessed", "INTEGER NOT NULL DEFAULT 0")
        for (column in listOf(
            "titleSortKey", "artistSortKey", "albumArtistSortKey", "albumSortKey",
            "addedAt", "durationMs", "year", "rating", "titleNorm", "artKey",
        )) {
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_$column` ON `songs` (`$column`)")
        }
    }

    private fun addOtherColumns(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "variants", "cueTrackNo", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "variants", "rgTrackGain", "REAL")
        addColumnIfMissing(db, "variants", "rgTrackPeak", "REAL")
        for (table in listOf("variants", "stem_sets")) {
            addColumnIfMissing(db, table, "offsetSamples", "INTEGER")
            addColumnIfMissing(db, table, "offsetSource", "TEXT")
            addColumnIfMissing(db, table, "offsetConfidence", "REAL")
        }
        addColumnIfMissing(db, "stems", "offsetSamples", "INTEGER")

        addColumnIfMissing(db, "library_health_issues", "detail", "TEXT")
        addColumnIfMissing(db, "library_health_issues", "detectedAt", "INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE library_health_issues SET detectedAt = createdAt")

        addColumnIfMissing(db, "playlists", "kind", "TEXT NOT NULL DEFAULT '${PlaylistKind.USER.name}'")
    }

    /** §4 [R4-03], through the same resolver the DAO and the scanner use. */
    private fun backfillEffectiveFlags(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "folders", "effectiveFlags", "INTEGER NOT NULL DEFAULT 0")
        val nodes = db.query("SELECT id, parentId, flags, flagsRecursive FROM folders").use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(EffectiveFlags.Node(c.getLong(0), if (c.isNull(1)) null else c.getLong(1), c.getInt(2), c.getInt(3)))
                }
            }
        }
        for ((id, flags) in EffectiveFlags.resolveAll(nodes)) {
            if (flags != 0) db.execSQL("UPDATE folders SET effectiveFlags = ? WHERE id = ?", arrayOf<Any>(flags, id))
        }
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_folders_effectiveFlags` ON `folders` (`effectiveFlags`)")
    }

    /** §4 [R4-01]. Items whose song is gone, or has no identity, keep the path they have. */
    private fun backfillPlaylistIdentity(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "playlist_items", "rootId", "INTEGER")
        addColumnIfMissing(db, "playlist_items", "cueTrackNo", "INTEGER NOT NULL DEFAULT 0")
        fun ofSong(column: String) = "(SELECT s.$column FROM songs s WHERE s.id = playlist_items.songId)"
        db.execSQL(
            "UPDATE playlist_items SET rootId = ${ofSong("rootId")}, relPath = ${ofSong("relPath")}, " +
                "cueTrackNo = ${ofSong("cueTrackNo")} " +
                "WHERE songId IN (SELECT id FROM songs WHERE rootId IS NOT NULL AND relPath IS NOT NULL)",
        )
    }

    private fun rekeyLyrics(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `lyrics` RENAME TO `lyrics_v12`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `lyrics` (`songId` INTEGER NOT NULL, `source` TEXT NOT NULL, " +
                "`synced` INTEGER NOT NULL, `body` TEXT NOT NULL, `offsetMs` INTEGER NOT NULL, " +
                "`userSelected` INTEGER NOT NULL, `sourceMtime` INTEGER, PRIMARY KEY(`songId`, `source`))",
        )
        db.execSQL(
            "INSERT INTO lyrics (songId, source, synced, body, offsetMs, userSelected, sourceMtime) " +
                "SELECT songId, source, synced, body, offsetMs, 0, NULL FROM lyrics_v12",
        )
        db.execSQL("DROP TABLE `lyrics_v12`")
    }

    private fun rebuildTagBackups(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tag_backups` RENAME TO `$LEGACY_TAG_BACKUPS`")
        listOf(
            "CREATE TABLE IF NOT EXISTS `tag_backups` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`rootId` INTEGER, `relPath` TEXT, `fileSize` INTEGER NOT NULL, `fileMtime` INTEGER NOT NULL, " +
                "`songId` INTEGER, `blobPath` TEXT NOT NULL, `sha256` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, " +
                "`createdAt` INTEGER NOT NULL)",
            "CREATE INDEX IF NOT EXISTS `index_tag_backups_songId` ON `tag_backups` (`songId`)",
            "CREATE INDEX IF NOT EXISTS `index_tag_backups_rootId_relPath` ON `tag_backups` (`rootId`, `relPath`)",
        ).forEach(db::execSQL)
    }

    /** `song_counters` and `daily_stats`, both from `play_events` (§14 [R14-11] event date, [R14-20]). */
    private fun rebuildStats(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `song_counters` (`songId` INTEGER NOT NULL, `playCount` INTEGER NOT NULL, " +
                "`skipCount` INTEGER NOT NULL, `firstPlayedAt` INTEGER, `lastPlayedAt` INTEGER, PRIMARY KEY(`songId`))",
        )
        db.execSQL("$COUNTERS_FROM_EVENTS GROUP BY songId")

        db.execSQL("DROP TABLE IF EXISTS `daily_stats`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `daily_stats` (`dateLocal` TEXT NOT NULL, `songId` INTEGER NOT NULL, " +
                "`plays` INTEGER NOT NULL, `msListened` INTEGER NOT NULL, `skips` INTEGER NOT NULL, " +
                "`msInst` INTEGER NOT NULL, `msStems` INTEGER NOT NULL, `practiceMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`dateLocal`, `songId`))",
        )
        db.execSQL(
            "INSERT INTO daily_stats (dateLocal, songId, plays, msListened, skips, msInst, msStems, practiceMs) " +
                "SELECT date(startedAt / 1000 + tzOffsetMin * 60, 'unixepoch') AS day, songId, SUM(completed), " +
                "SUM(msListened), SUM(CASE WHEN $EVENT_IS_SKIP THEN 1 ELSE 0 END), SUM(msInst), SUM(msStems), " +
                "SUM(practiceMs) FROM play_events GROUP BY day, songId",
        )
    }
}
