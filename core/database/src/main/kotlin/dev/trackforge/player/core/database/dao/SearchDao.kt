package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import dev.trackforge.player.core.model.Song

@Dao
interface SearchDao {
    /**
     * §7 candidate retrieval over the v13 `search_index` ([R7-01]/[R7-02]): returns song ids only;
     * callers load the rows they rank through [getResolvedByIds] and rank per the §7 tier spec.
     * [ftsQuery] is FTS4 MATCH syntax over folded tokens (the repository builds an
     * OR-of-prefix-tokens query so partial matches surface as low-tier candidates rather than
     * being AND-ed away). Missing and rule-excluded songs, hidden cue sources (§5) and songs of
     * disabled roots (§19.1) are filtered here, at query time, so none of those flips reindex.
     */
    @Query(
        "SELECT songs.id FROM search_index JOIN songs ON songs.id = search_index.rowid " +
            "WHERE search_index MATCH :ftsQuery AND songs.missing = 0 AND songs.excluded = 0 " +
            "AND songs.isCueSource = 0 AND $SONG_ROOT_ENABLED",
    )
    suspend fun searchSongIds(ftsQuery: String): List<Long>

    /**
     * Narrow row load for ranking: the tag-mask-resolved rows (`songs_resolved`, §5 [R5-43]) of
     * [ids] only. Callers chunk [ids] below the SQLite variable limit ([MAX_IDS_PER_QUERY]).
     */
    @Query("SELECT * FROM songs_resolved WHERE id IN (:ids)")
    suspend fun getResolvedByIds(ids: List<Long>): List<Song>

    companion object {
        /** Framework SQLite on API 26 caps bound variables at 999. */
        const val MAX_IDS_PER_QUERY = 900
    }
}
