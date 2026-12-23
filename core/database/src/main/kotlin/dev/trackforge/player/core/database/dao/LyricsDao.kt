package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.trackforge.player.core.model.Lyrics
import dev.trackforge.player.core.model.LyricsSource
import kotlinx.coroutines.flow.Flow

/** Which of a song's per-source rows is shown: the picked one, else embedded, sidecar, online. */
private const val SHOWN_FIRST =
    "ORDER BY userSelected DESC, CASE source WHEN 'EMBEDDED' THEN 0 WHEN 'LRC' THEN 1 ELSE 2 END LIMIT 1"

@Dao
interface LyricsDao {
    /** The row shown for the song. */
    @Query("SELECT * FROM lyrics WHERE songId = :songId $SHOWN_FIRST")
    fun observe(songId: Long): Flow<Lyrics?>

    /** The row shown for the song. */
    @Query("SELECT * FROM lyrics WHERE songId = :songId $SHOWN_FIRST")
    suspend fun get(songId: Long): Lyrics?

    @Query("SELECT * FROM lyrics WHERE songId = :songId")
    suspend fun getAll(songId: Long): List<Lyrics>

    @Upsert
    suspend fun upsert(lyrics: Lyrics)

    @Query("UPDATE lyrics SET userSelected = 0 WHERE songId = :songId")
    suspend fun clearSelection(songId: Long)

    /**
     * Stores [lyrics] and makes it the row shown. It is marked as picked only when the song has a
     * row from another source to be picked over.
     */
    @Transaction
    suspend fun upsertShown(lyrics: Lyrics): Lyrics {
        val hasOther = getAll(lyrics.songId).any { it.source != lyrics.source }
        clearSelection(lyrics.songId)
        val row = lyrics.copy(userSelected = hasOther)
        upsert(row)
        return row
    }

    @Query("UPDATE lyrics SET offsetMs = :offsetMs WHERE songId = :songId AND source = :source")
    suspend fun setOffset(songId: Long, source: LyricsSource, offsetMs: Long)
}
