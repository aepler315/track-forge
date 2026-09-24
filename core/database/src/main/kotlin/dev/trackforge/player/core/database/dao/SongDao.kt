package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.flow.Flow

@Dao
interface SongDao {
    @Query("SELECT * FROM songs WHERE missing = 0 AND isCueSource = 0 ORDER BY title")
    fun observeAll(): Flow<List<Song>>

    @Query("SELECT * FROM songs WHERE folderId = :folderId AND missing = 0 AND isCueSource = 0")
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

    @Query("SELECT songs.* FROM songs JOIN folders ON songs.folderId = folders.id WHERE folders.rootId = :rootId")
    suspend fun getByRoot(rootId: Long): List<Song>

    @Query("SELECT * FROM songs WHERE missing = 1 ORDER BY fileName")
    fun observeMissing(): Flow<List<Song>>

    /** §5/§15: resolved-empty art. Null artSource is "not scanned yet" and is not this bucket. */
    @Query("SELECT * FROM songs WHERE missing = 0 AND isCueSource = 0 AND artSource = 'none' ORDER BY fileName")
    fun observeNoArt(): Flow<List<Song>>

    @Query("SELECT * FROM songs WHERE missing = 0")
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
