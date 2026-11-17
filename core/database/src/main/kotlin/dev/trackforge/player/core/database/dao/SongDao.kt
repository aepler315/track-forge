package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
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

@Dao
interface SongDao {
    /** Browsable library: present, not a hidden cue source, root enabled. */
    @Query("SELECT * FROM songs WHERE missing = 0 AND isCueSource = 0 AND $SONG_ROOT_ENABLED ORDER BY title")
    fun observeAll(): Flow<List<Song>>

    @Query(
        "SELECT * FROM songs WHERE folderId = :folderId AND missing = 0 AND isCueSource = 0 " +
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

    @Query("SELECT * FROM songs WHERE missing = 1 ORDER BY fileName")
    fun observeMissing(): Flow<List<Song>>

    /** §5/§15: resolved-empty art. Null artSource is "not scanned yet" and is not this bucket. */
    @Query("SELECT * FROM songs WHERE missing = 0 AND isCueSource = 0 AND artSource = 'none' ORDER BY fileName")
    fun observeNoArt(): Flow<List<Song>>

    /**
     * Every browsable song (same filter as [observeAll]): search's fuzzy fallback and other
     * one-shot reads must not surface hidden cue sources or songs of disabled roots.
     */
    @Query("SELECT * FROM songs WHERE missing = 0 AND isCueSource = 0 AND $SONG_ROOT_ENABLED")
    suspend fun getAllActive(): List<Song>

    @Upsert
    suspend fun upsert(song: Song): Long

    @Query("UPDATE songs SET missing = 1 WHERE id IN (:ids)")
    suspend fun markMissing(ids: List<Long>)

    @Query("UPDATE songs SET missing = 0 WHERE id IN (:ids)")
    suspend fun markPresent(ids: List<Long>)

    @Query("DELETE FROM songs WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("UPDATE songs SET favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE songs SET rating = :rating WHERE id = :id")
    suspend fun setRating(id: Long, rating: Int)
}
