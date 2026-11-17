package dev.trackforge.player.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.trackforge.player.core.database.MigrationSupport.addColumnIfMissing
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.RootKeys
import java.text.Normalizer

/**
 * Schema 9 → 10 (plan v1.1 §4 / §4.1 [R4.1-08], gaps `db-indices-and-constraints`,
 * `db-model-field-conformance`):
 *  - portable file identity [R4-01]: `songs.rootId/relPath/cueTrackNo` with
 *    UNIQUE(rootId, relPath, cueTrackNo), `variants.rootId/relPath`, `stem_sets.rootId`,
 *    `stems.relPath` — backfilled from folder relPath + fileName (cue track from the legacy
 *    `#cue=N` docUri suffix), or from the SAF document ID under the root's tree;
 *  - roots: `rootKey` (UNIQUE), `volumeUuid`, `availability`, `lastSeenAt`;
 *  - `practice_state.updatedAt`;
 *  - the hot-path indices (songs, folders, variants, stem_sets, stems, play_events,
 *    playlist_items, queue_items, practice_loops, practice_markers).
 *
 * Only `ALTER TABLE ADD COLUMN` and `CREATE INDEX` touch existing tables — `songs` must never be
 * rebuilt, because the FTS content-sync triggers live on it.
 *
 * Unique keys are made safe before their index is built, without deleting user data (R4-02):
 *  - duplicate folders (rootId, relPath) are merged into the lowest id (songs and child folders
 *    re-pointed, flag bits OR-ed so PRIVATE etc. fail closed);
 *  - when two songs resolve to the same identity, the present (non-missing), lowest-id row
 *    keeps it and the other keeps a NULL identity (SQLite UNIQUE ignores NULLs) — its history,
 *    playlists and stats stay attached;
 *  - when two roots derive the same rootKey (one tree registered twice), the lowest id keeps it.
 */
internal object Migration9To10 : Migration(9, 10) {

    private const val INDEX_SQL_SONGS_IDENTITY =
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_songs_rootId_relPath_cueTrackNo` " +
            "ON `songs` (`rootId`, `relPath`, `cueTrackNo`)"

    private val CUE_SUFFIX = Regex("#cue=(\\d+)$")

    override fun migrate(db: SupportSQLiteDatabase) {
        addColumns(db)
        val roots = backfillRoots(db)
        mergeDuplicateFolders(db)
        backfillSongIdentity(db, roots)
        backfillVariantIdentity(db, roots)
        backfillStemIdentity(db, roots)
        createIndices(db)
    }

    private fun addColumns(db: SupportSQLiteDatabase) {
        addColumnIfMissing(db, "roots", "rootKey", "TEXT")
        addColumnIfMissing(db, "roots", "volumeUuid", "TEXT")
        addColumnIfMissing(db, "roots", "availability", "TEXT NOT NULL DEFAULT '${RootAvailability.OK.name}'")
        addColumnIfMissing(db, "roots", "lastSeenAt", "INTEGER")
        addColumnIfMissing(db, "songs", "rootId", "INTEGER")
        addColumnIfMissing(db, "songs", "relPath", "TEXT")
        addColumnIfMissing(db, "songs", "cueTrackNo", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "variants", "rootId", "INTEGER")
        addColumnIfMissing(db, "variants", "relPath", "TEXT")
        addColumnIfMissing(db, "stem_sets", "rootId", "INTEGER")
        addColumnIfMissing(db, "stems", "relPath", "TEXT")
        addColumnIfMissing(db, "practice_state", "updatedAt", "INTEGER NOT NULL DEFAULT 0")
    }

    private data class RootRow(val id: Long, val type: String, val treeUri: String)

    /** Derives rootKey/volumeUuid; returns roots in sortOrder (the §5 precedence order). */
    private fun backfillRoots(db: SupportSQLiteDatabase): List<RootRow> {
        val rows = mutableListOf<RootRow>()
        db.query("SELECT id, type, treeUri FROM roots ORDER BY id").use { c ->
            while (c.moveToNext()) rows += RootRow(c.getLong(0), c.getString(1), c.getString(2))
        }
        val usedKeys = HashSet<String>()
        for (row in rows) {
            val identity = RootKeys.derive(row.treeUri) ?: continue
            val key = identity.rootKey.takeIf { usedKeys.add(it) }
            db.execSQL(
                "UPDATE roots SET rootKey = ?, volumeUuid = ? WHERE id = ?",
                arrayOf<Any?>(key, identity.volumeUuid, row.id),
            )
        }
        val ordered = mutableListOf<RootRow>()
        db.query("SELECT id, type, treeUri FROM roots ORDER BY sortOrder, id").use { c ->
            while (c.moveToNext()) ordered += RootRow(c.getLong(0), c.getString(1), c.getString(2))
        }
        return ordered
    }

    private fun mergeDuplicateFolders(db: SupportSQLiteDatabase) {
        data class FolderRow(
            val id: Long,
            val rootId: Long,
            val relPath: String,
            val flags: Int,
            val recursive: Int,
            val disabledTagFields: String,
        )
        val all = mutableListOf<FolderRow>()
        db.query("SELECT id, rootId, relPath, flags, flagsRecursive, disabledTagFields FROM folders ORDER BY id").use { c ->
            while (c.moveToNext()) {
                all += FolderRow(c.getLong(0), c.getLong(1), c.getString(2), c.getInt(3), c.getInt(4), c.getString(5) ?: "")
            }
        }
        all.groupBy { it.rootId to it.relPath }.values.filter { it.size > 1 }.forEach { group ->
            val keep = group.first()
            val losers = group.drop(1)
            val flags = group.fold(0) { acc, f -> acc or f.flags }
            val recursive = group.fold(0) { acc, f -> acc or f.recursive }
            // Tag masks are unioned for the same fail-closed reason (TagMaskField names, comma list).
            val tagMask = group.flatMap { f -> f.disabledTagFields.split(',').map { it.trim() } }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(",")
            db.execSQL(
                "UPDATE folders SET flags = ?, flagsRecursive = ?, disabledTagFields = ? WHERE id = ?",
                arrayOf<Any>(flags, recursive, tagMask, keep.id),
            )
            for (loser in losers) {
                db.execSQL("UPDATE songs SET folderId = ? WHERE folderId = ?", arrayOf<Any>(keep.id, loser.id))
                db.execSQL("UPDATE folders SET parentId = ? WHERE parentId = ?", arrayOf<Any>(keep.id, loser.id))
                repointFolderContexts(db, from = loser.id, to = keep.id)
                db.execSQL("DELETE FROM folders WHERE id = ?", arrayOf<Any>(loser.id))
            }
        }
    }

    /**
     * Playback/history contexts that encode a folder id (PlaybackContext: `folder` = the id,
     * `album` = `<folderId>\u0001<title>`) follow a merged folder so a restored context keeps
     * its pool and stats drill-downs keep their source.
     */
    private fun repointFolderContexts(db: SupportSQLiteDatabase, from: Long, to: Long) {
        val fromAlbumPrefix = "$from\u0001"
        val toAlbumPrefix = "$to\u0001"
        for (table in listOf("playback_state", "play_events")) {
            db.execSQL(
                "UPDATE `$table` SET contextId = ? WHERE contextType = 'folder' AND contextId = ?",
                arrayOf<Any>(to.toString(), from.toString()),
            )
            db.execSQL(
                "UPDATE `$table` SET contextId = ? || substr(contextId, ?) " +
                    "WHERE contextType = 'album' AND substr(contextId, 1, ?) = ?",
                arrayOf<Any>(toAlbumPrefix, fromAlbumPrefix.length + 1, fromAlbumPrefix.length, fromAlbumPrefix),
            )
        }
    }

    private fun backfillSongIdentity(db: SupportSQLiteDatabase, roots: List<RootRow>) {
        data class Resolved(val id: Long, val rootId: Long, val relPath: String, val cueTrackNo: Int)
        val mainRoots = roots.filter { it.type == "MAIN" }
        val candidates = mutableListOf<Resolved>()
        db.query(
            "SELECT s.id, s.fileName, s.docUri, s.isCueChild, f.rootId, f.relPath " +
                "FROM songs s LEFT JOIN folders f ON s.folderId = f.id " +
                // Present rows first, then oldest: the winner of an identity collision.
                "ORDER BY s.missing ASC, s.id ASC",
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val fileName = c.getString(1)
                val docUri = c.getString(2)
                val isCueChild = c.getInt(3) != 0
                val cueTrackNo = if (isCueChild) {
                    CUE_SUFFIX.find(docUri)?.groupValues?.get(1)?.toIntOrNull() ?: continue
                } else {
                    0
                }
                val (rootId, relPath) = if (!c.isNull(4)) {
                    val folderRelPath = c.getString(5)
                    c.getLong(4) to (if (folderRelPath.isEmpty()) fileName else "$folderRelPath/$fileName")
                } else {
                    // Orphaned folderId: fall back to the document ID under a MAIN root's tree
                    // (songs never belong to INSTRUMENTAL/STEMS roots).
                    resolveUnderRoots(mainRoots, docUri) ?: continue
                }
                candidates += Resolved(id, rootId, nfc(relPath), cueTrackNo)
            }
        }
        val used = HashSet<Triple<Long, String, Int>>()
        for (row in candidates) {
            if (!used.add(Triple(row.rootId, row.relPath, row.cueTrackNo))) continue
            db.execSQL(
                "UPDATE songs SET rootId = ?, relPath = ?, cueTrackNo = ? WHERE id = ?",
                arrayOf<Any>(row.rootId, row.relPath, row.cueTrackNo, row.id),
            )
        }
    }

    private fun backfillVariantIdentity(db: SupportSQLiteDatabase, roots: List<RootRow>) {
        val updates = mutableListOf<Array<Any>>()
        db.query("SELECT songId, type, docUri FROM variants").use { c ->
            while (c.moveToNext()) {
                val (rootId, relPath) = resolveUnderRoots(roots, c.getString(2), preferNonMain = true) ?: continue
                updates += arrayOf(rootId, nfc(relPath), c.getLong(0), c.getString(1))
            }
        }
        updates.forEach {
            db.execSQL("UPDATE variants SET rootId = ?, relPath = ? WHERE songId = ? AND type = ?", it)
        }
    }

    private fun backfillStemIdentity(db: SupportSQLiteDatabase, roots: List<RootRow>) {
        val setRoots = HashMap<Long, RootRow>()
        db.query("SELECT id, dirDocUri FROM stem_sets").use { c ->
            while (c.moveToNext()) {
                val root = roots.sortedForVariants().firstOrNull {
                    RootKeys.relPathUnderTree(it.treeUri, c.getString(1)) != null
                } ?: continue
                setRoots[c.getLong(0)] = root
            }
        }
        setRoots.forEach { (setId, root) ->
            db.execSQL("UPDATE stem_sets SET rootId = ? WHERE id = ?", arrayOf<Any>(root.id, setId))
        }
        val stemUpdates = mutableListOf<Array<Any>>()
        db.query("SELECT id, stemSetId, docUri FROM stems").use { c ->
            while (c.moveToNext()) {
                val root = setRoots[c.getLong(1)] ?: continue
                val relPath = RootKeys.relPathUnderTree(root.treeUri, c.getString(2)) ?: continue
                stemUpdates += arrayOf(nfc(relPath), c.getLong(0))
            }
        }
        stemUpdates.forEach { db.execSQL("UPDATE stems SET relPath = ? WHERE id = ?", it) }
    }

    private fun createIndices(db: SupportSQLiteDatabase) {
        // Exact DDL from schemas/.../10.json.
        listOf(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_roots_rootKey` ON `roots` (`rootKey`)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_folders_rootId_relPath` ON `folders` (`rootId`, `relPath`)",
            "CREATE INDEX IF NOT EXISTS `index_folders_parentId` ON `folders` (`parentId`)",
            INDEX_SQL_SONGS_IDENTITY,
            "CREATE INDEX IF NOT EXISTS `index_songs_docUri` ON `songs` (`docUri`)",
            "CREATE INDEX IF NOT EXISTS `index_songs_normKey` ON `songs` (`normKey`)",
            "CREATE INDEX IF NOT EXISTS `index_songs_folderId` ON `songs` (`folderId`)",
            "CREATE INDEX IF NOT EXISTS `index_songs_cueSourceSongId` ON `songs` (`cueSourceSongId`)",
            "CREATE INDEX IF NOT EXISTS `index_variants_docUri` ON `variants` (`docUri`)",
            "CREATE INDEX IF NOT EXISTS `index_stem_sets_songId` ON `stem_sets` (`songId`)",
            "CREATE INDEX IF NOT EXISTS `index_stem_sets_dirDocUri` ON `stem_sets` (`dirDocUri`)",
            "CREATE INDEX IF NOT EXISTS `index_stems_stemSetId` ON `stems` (`stemSetId`)",
            "CREATE INDEX IF NOT EXISTS `index_queue_items_position` ON `queue_items` (`position`)",
            "CREATE INDEX IF NOT EXISTS `index_playlist_items_playlistId_position` " +
                "ON `playlist_items` (`playlistId`, `position`)",
            "CREATE INDEX IF NOT EXISTS `index_play_events_songId_startedAt` ON `play_events` (`songId`, `startedAt`)",
            "CREATE INDEX IF NOT EXISTS `index_play_events_startedAt` ON `play_events` (`startedAt`)",
            "CREATE INDEX IF NOT EXISTS `index_practice_loops_songId` ON `practice_loops` (`songId`)",
            "CREATE INDEX IF NOT EXISTS `index_practice_markers_songId` ON `practice_markers` (`songId`)",
        ).forEach(db::execSQL)
    }

    /** Variant/stem trees: prefer INSTRUMENTAL/STEMS roots over a MAIN root that contains them. */
    private fun List<RootRow>.sortedForVariants(): List<RootRow> = sortedBy { if (it.type == "MAIN") 1 else 0 }

    private fun resolveUnderRoots(
        roots: List<RootRow>,
        docUri: String,
        preferNonMain: Boolean = false,
    ): Pair<Long, String>? {
        val ordered = if (preferNonMain) roots.sortedForVariants() else roots
        for (root in ordered) {
            val relPath = RootKeys.relPathUnderTree(root.treeUri, docUri) ?: continue
            if (relPath.isNotEmpty()) return root.id to relPath
        }
        return null
    }

    private fun nfc(path: String): String = Normalizer.normalize(path, Normalizer.Form.NFC)
}
