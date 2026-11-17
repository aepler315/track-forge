package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.flow.Flow

/**
 * §4 roots.enabled / §19.1 per-root enable as a query-time filter: a song whose root row exists
 * and is disabled is hidden from every browse/search/playback-context read. The root is the
 * song's identity root, or — for rows whose identity is unresolved (NULL rootId: v10 backfill
 * collision losers, unplaceable rows) — its folder's root. A song with no resolvable root (or a
 * root row that no longer exists) stays visible — hiding is opt-in by the root, never a side
 * effect of incomplete identity.
 */
internal const val SONG_ROOT_ENABLED =
    "NOT EXISTS (SELECT 1 FROM roots r WHERE r.enabled = 0 AND r.id = " +
        "COALESCE(songs.rootId, (SELECT f.rootId FROM folders f WHERE f.id = songs.folderId)))"

/** §5 scan prefetch: one row per song for the in-memory normKey index (no per-file lookups). */
data class SongKeyRow(
    val id: Long,
    val normKey: String,
    /** Identity root, else the folder's root for rows whose identity is unresolved. */
    val rootId: Long?,
    val missing: Boolean,
)

@Dao
interface SongDao {
    /** Browsable library: present, not a hidden cue source, root enabled. */
    @Query("SELECT * FROM songs WHERE missing = 0 AND excluded = 0 AND isCueSource = 0 AND $SONG_ROOT_ENABLED ORDER BY title")
    fun observeAll(): Flow<List<Song>>

    /** Count of [observeAll]'s rows (§18.0 Setup completion card, BN-214). */
    @Query("SELECT COUNT(*) FROM songs WHERE missing = 0 AND excluded = 0 AND isCueSource = 0 AND $SONG_ROOT_ENABLED")
    fun observeBrowsableCount(): Flow<Int>

    @Query(
        "SELECT * FROM songs WHERE folderId = :folderId AND missing = 0 AND excluded = 0 AND isCueSource = 0 " +
            "AND $SONG_ROOT_ENABLED",
    )
    fun observeByFolder(folderId: Long): Flow<List<Song>>

    @Query("SELECT * FROM songs WHERE cueSourceSongId = :sourceSongId")
    suspend fun getCueChildren(sourceSongId: Long): List<Song>

    @Query("SELECT * FROM songs WHERE id = :id")
    suspend fun getById(id: Long): Song?

    @Query("SELECT * FROM songs WHERE folderId = :folderId")
    suspend fun getByFolder(folderId: Long): List<Song>

    @Query("SELECT * FROM songs WHERE normKey = :normKey LIMIT 1")
    suspend fun findByNormKey(normKey: String): Song?

    @Query(
        "SELECT songs.* FROM songs JOIN folders ON songs.folderId = folders.id " +
            "WHERE songs.normKey = :normKey AND folders.rootId = :rootId LIMIT 1",
    )
    suspend fun findByNormKeyInRoot(normKey: String, rootId: Long): Song?

    @Query("SELECT * FROM songs WHERE docUri = :docUri LIMIT 1")
    suspend fun findByDocUri(docUri: String): Song?

    /** §4 [R4-01] portable identity lookup (UNIQUE rootId, relPath, cueTrackNo). */
    @Query(
        "SELECT * FROM songs WHERE rootId = :rootId AND relPath = :relPath AND cueTrackNo = :cueTrackNo LIMIT 1",
    )
    suspend fun findByIdentity(rootId: Long, relPath: String, cueTrackNo: Int): Song?

    @Query("SELECT songs.* FROM songs JOIN folders ON songs.folderId = folders.id WHERE folders.rootId = :rootId")
    suspend fun getByRoot(rootId: Long): List<Song>

    /**
     * §5 scan prefetch for one root: identity rows (`rootId`, on the unique-index prefix) plus
     * legacy rows whose identity is unresolved but whose folder belongs to the root.
     */
    @Query(
        "SELECT * FROM songs WHERE rootId = :rootId OR " +
            "(rootId IS NULL AND folderId IN (SELECT id FROM folders WHERE rootId = :rootId))",
    )
    suspend fun getByRootForScan(rootId: Long): List<Song>

    /**
     * Songs of soft-disabled roots (R5-21: kept and hidden) are left out, so they never win a
     * duplicate-main collision against, or capture variants/stems of, an enabled root (BN-075).
     * Rule-excluded rows (R5-19) count as not present, like missing ones.
     */
    @Query(
        "SELECT id, normKey, (missing = 1 OR excluded = 1) AS missing, " +
            "COALESCE(rootId, (SELECT f.rootId FROM folders f WHERE f.id = songs.folderId)) AS rootId " +
            "FROM songs WHERE $SONG_ROOT_ENABLED ORDER BY id",
    )
    suspend fun getKeyIndex(): List<SongKeyRow>

    /** §5 R5-18: a moved cue source carries its children (same old relPath, cueTrackNo > 0). */
    @Query(
        "UPDATE songs SET relPath = :newRelPath, folderId = :folderId " +
            "WHERE rootId = :rootId AND relPath = :oldRelPath AND cueTrackNo > 0",
    )
    suspend fun repointCueChildren(rootId: Long, oldRelPath: String, newRelPath: String, folderId: Long)

    /** Quick-scan fast path for an unchanged file: refresh the docUri cache, clear missing/excluded. */
    @Query("UPDATE songs SET docUri = :docUri, missing = 0, excluded = 0 WHERE id = :id")
    suspend fun refreshPresent(id: Long, docUri: String)

    @Query("UPDATE songs SET isCueSource = :isCueSource WHERE id = :id")
    suspend fun setCueSource(id: Long, isCueSource: Boolean)

    @Query("SELECT DISTINCT folderId FROM songs WHERE folderId IN (SELECT id FROM folders WHERE rootId = :rootId)")
    suspend fun folderIdsInRoot(rootId: Long): List<Long>

    /** Health "Missing files" bucket; rule-excluded rows are never in it (R5-19). */
    @Query("SELECT * FROM songs WHERE missing = 1 AND excluded = 0 ORDER BY fileName")
    fun observeMissing(): Flow<List<Song>>

    /** §5/§15: resolved-empty art. Null artSource is "not scanned yet" and is not this bucket. */
    @Query("SELECT * FROM songs WHERE missing = 0 AND excluded = 0 AND isCueSource = 0 AND artSource = 'none' ORDER BY fileName")
    fun observeNoArt(): Flow<List<Song>>

    /**
     * Every browsable song (same filter as [observeAll]): search's fuzzy fallback and other
     * one-shot reads must not surface hidden cue sources or songs of disabled roots.
     */
    @Query("SELECT * FROM songs WHERE missing = 0 AND excluded = 0 AND isCueSource = 0 AND $SONG_ROOT_ENABLED")
    suspend fun getAllActive(): List<Song>

    @Upsert
    suspend fun upsert(song: Song): Long

    @Query("UPDATE songs SET missing = 1, excluded = 0 WHERE id IN (:ids)")
    suspend fun markMissing(ids: List<Long>)

    /** §5 [R5-19]: dropped by a scanner rule — hidden, but not missing (absent from Health). */
    @Query("UPDATE songs SET excluded = 1, missing = 0 WHERE id IN (:ids)")
    suspend fun markExcluded(ids: List<Long>)

    @Query("UPDATE songs SET missing = 0, excluded = 0 WHERE id IN (:ids)")
    suspend fun markPresent(ids: List<Long>)

    @Query("DELETE FROM songs WHERE id IN (:ids)")
    suspend fun deleteSongRows(ids: List<Long>)

    @Query("DELETE FROM search_index WHERE rowid IN (:ids)")
    suspend fun deleteSearchIndexRows(ids: List<Long>)

    /**
     * Deletes song rows and their §7 `search_index` rows together (v13, [R7-02]): the standalone
     * FTS table has no Room content sync, so every delete path (file delete, Health purge) keeps
     * the index clean through this one method.
     */
    @Transaction
    suspend fun deleteByIds(ids: List<Long>) {
        if (ids.isEmpty()) return
        deleteSearchIndexRows(ids)
        deleteSongRows(ids)
    }

    @Query("UPDATE songs SET favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    /** §5 [R5-31]: an in-app edit makes the rating USER-owned (scans stop overwriting it). */
    @Query("UPDATE songs SET rating = :rating, ratingSource = 'USER', ratingUpdatedAt = :updatedAt WHERE id = :id")
    suspend fun setRating(id: Long, rating: Int, updatedAt: Long)
}
