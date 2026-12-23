package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query

/** One `search_index` hit: enough to filter by folder before any song row is loaded. */
data class SearchHit(val songId: Long, val folderId: Long)

@Dao
interface SearchDao {
    /**
     * Candidate retrieval only; callers rank per the §7 tier spec in Kotlin and load the song rows
     * they keep. [ftsQuery] is FTS4 MATCH syntax over folded terms (the repository builds an
     * OR-of-prefix-tokens query so partial matches surface as low-tier candidates rather than being
     * AND-ed away). Hidden cue sources (§5) and songs of disabled roots (§19.1) are never candidates.
     */
    @Query(
        "SELECT songs.id AS songId, songs.folderId AS folderId " +
            "FROM search_index JOIN songs ON songs.id = search_index.rowid " +
            "WHERE search_index MATCH :ftsQuery AND songs.missing = 0 AND songs.excluded = 0 AND songs.isCueSource = 0 " +
            "AND $SONG_ROOT_ENABLED ORDER BY songs.id",
    )
    suspend fun searchSongIds(ftsQuery: String): List<SearchHit>
}
