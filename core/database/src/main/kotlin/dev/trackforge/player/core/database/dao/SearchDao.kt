package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import dev.trackforge.player.core.model.Song

@Dao
interface SearchDao {
    /**
     * Candidate retrieval only — callers rank per the §7 tier spec in Kotlin. [ftsQuery] is
     * FTS4 MATCH syntax (the repository builds an OR-of-prefix-tokens query so partial matches
     * surface as low-tier candidates rather than being AND-ed away). Hidden cue sources (§5)
     * and songs of disabled roots (§19.1) are never candidates.
     */
    @Query(
        "SELECT songs.* FROM songs JOIN songs_fts ON songs.id = songs_fts.rowid " +
            "WHERE songs_fts MATCH :ftsQuery AND songs.missing = 0 AND songs.excluded = 0 AND songs.isCueSource = 0 " +
            "AND $SONG_ROOT_ENABLED",
    )
    suspend fun searchSongCandidates(ftsQuery: String): List<Song>
}
