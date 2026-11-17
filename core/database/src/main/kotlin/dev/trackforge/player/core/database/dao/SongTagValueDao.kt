package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import dev.trackforge.player.core.model.SongTagValue

/** §4 `song_tag_values`: ordered list values per (song, field). */
@Dao
interface SongTagValueDao {
    @Query("SELECT * FROM song_tag_values WHERE songId = :songId ORDER BY field, ordinal")
    suspend fun getForSong(songId: Long): List<SongTagValue>

    @Query("DELETE FROM song_tag_values WHERE songId = :songId")
    suspend fun deleteForSong(songId: Long)

    @Query("DELETE FROM song_tag_values WHERE songId IN (:songIds)")
    suspend fun deleteForSongs(songIds: List<Long>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(values: List<SongTagValue>)

    /** Replaces every list of [songId] with [values] (all must carry [songId]). */
    @Transaction
    suspend fun replaceForSong(songId: Long, values: List<SongTagValue>) {
        deleteForSong(songId)
        if (values.isNotEmpty()) insertAll(values.map { it.copy(songId = songId) })
    }
}
