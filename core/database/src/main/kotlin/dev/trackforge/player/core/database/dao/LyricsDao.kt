package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.Lyrics
import dev.trackforge.player.core.model.LyricsSource
import kotlinx.coroutines.flow.Flow

/**
 * §4 / §15 lyrics, one row per (songId, source) since v13. The single-row reads return the
 * preferred row: a user-selected source first, then embedded > sidecar .lrc > online.
 */
private const val PREFERRED_ORDER =
    "ORDER BY userSelected DESC, CASE source WHEN 'EMBEDDED' THEN 0 WHEN 'LRC' THEN 1 ELSE 2 END LIMIT 1"

@Dao
interface LyricsDao {
    @Query("SELECT * FROM lyrics WHERE songId = :songId $PREFERRED_ORDER")
    fun observe(songId: Long): Flow<Lyrics?>

    @Query("SELECT * FROM lyrics WHERE songId = :songId $PREFERRED_ORDER")
    suspend fun get(songId: Long): Lyrics?

    @Query("SELECT * FROM lyrics WHERE songId = :songId AND source = :source")
    suspend fun getBySource(songId: Long, source: LyricsSource): Lyrics?

    @Query("SELECT * FROM lyrics WHERE songId = :songId")
    suspend fun getAllForSong(songId: Long): List<Lyrics>

    @Upsert
    suspend fun upsert(lyrics: Lyrics)

    /** The display offset is per song: every source row of [songId] follows it. */
    @Query("UPDATE lyrics SET offsetMs = :offsetMs WHERE songId = :songId")
    suspend fun setOffset(songId: Long, offsetMs: Long)

    @Query("DELETE FROM lyrics WHERE songId = :songId AND source = :source")
    suspend fun delete(songId: Long, source: LyricsSource)
}
