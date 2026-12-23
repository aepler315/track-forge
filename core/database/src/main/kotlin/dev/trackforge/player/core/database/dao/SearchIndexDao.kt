package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import dev.trackforge.player.core.database.SearchIndexRow
import dev.trackforge.player.core.database.SongResolved

/** §7 `search_index` writes and the resolved text they are built from. Reads go through [SearchDao]. */
@Dao
interface SearchIndexDao {
    @Query("SELECT * FROM songs_resolved WHERE songId IN (:songIds)")
    suspend fun resolved(songIds: List<Long>): List<SongResolved>

    /** Keyset page over every song, for a rebuild. */
    @Query("SELECT * FROM songs_resolved WHERE songId > :afterId ORDER BY songId LIMIT :limit")
    suspend fun resolvedPage(afterId: Long, limit: Int): List<SongResolved>

    @Insert
    suspend fun insertAll(rows: List<SearchIndexRow>)

    @Query("DELETE FROM search_index WHERE rowid IN (:songIds)")
    suspend fun delete(songIds: List<Long>)

    @Query("DELETE FROM search_index")
    suspend fun clear()

    @Query("SELECT rowid, * FROM search_index WHERE rowid = :songId")
    suspend fun get(songId: Long): SearchIndexRow?

    @Query("SELECT COUNT(*) FROM search_index")
    suspend fun count(): Int

    /** Replaces the rows of [songIds] with [rows]; ids without a row leave the index. */
    @Transaction
    suspend fun replace(songIds: List<Long>, rows: List<SearchIndexRow>) {
        delete(songIds)
        if (rows.isNotEmpty()) insertAll(rows)
    }
}
