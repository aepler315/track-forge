package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.Lyrics
import kotlinx.coroutines.flow.Flow

@Dao
interface LyricsDao {
    @Query("SELECT * FROM lyrics WHERE songId = :songId")
    fun observe(songId: Long): Flow<Lyrics?>

    @Query("SELECT * FROM lyrics WHERE songId = :songId")
    suspend fun get(songId: Long): Lyrics?

    @Upsert
    suspend fun upsert(lyrics: Lyrics)

    @Query("UPDATE lyrics SET offsetMs = :offsetMs WHERE songId = :songId")
    suspend fun setOffset(songId: Long, offsetMs: Long)
}
