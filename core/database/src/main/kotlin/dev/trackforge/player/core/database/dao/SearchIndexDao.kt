package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import dev.trackforge.player.core.database.SearchIndexEntry

/** Columns `SearchIndexMaintainer` folds into one `search_index` row (§7 [R7-05] coverage). */
data class SearchIndexSource(
    val id: Long,
    val title: String?,
    val artist: String?,
    val albumArtist: String?,
    val album: String?,
    val genre: String?,
    val composer: String?,
    val comment: String?,
    val fileName: String,
    val relPath: String?,
)

/**
 * §7 v13 `search_index` access (FTS4, docid = songs.id). FTS tables have no conflict resolution
 * on the docid worth relying on, so writes are delete-then-insert ([replace]).
 */
@Dao
interface SearchIndexDao {
    /** Tag-mask-resolved source text of [ids] (§5 [R5-43]); chunk below 999 variables. */
    @Query(
        "SELECT id, title, artist, albumArtist, album, genre, composer, comment, fileName, relPath " +
            "FROM songs_resolved WHERE id IN (:ids)",
    )
    suspend fun sourcesByIds(ids: List<Long>): List<SearchIndexSource>

    /** Keyset page of every song's source text, ascending id, for a full rebuild. */
    @Query(
        "SELECT id, title, artist, albumArtist, album, genre, composer, comment, fileName, relPath " +
            "FROM songs_resolved WHERE id > :afterId ORDER BY id LIMIT :limit",
    )
    suspend fun sourcesPage(afterId: Long, limit: Int): List<SearchIndexSource>

    @Insert
    suspend fun insertAll(rows: List<SearchIndexEntry>)

    @Query("DELETE FROM search_index WHERE rowid IN (:songIds)")
    suspend fun deleteByIds(songIds: List<Long>)

    @Query("DELETE FROM search_index")
    suspend fun deleteAll()

    @Query(
        "SELECT rowid, title, artist, albumArtist, album, genre, composer, comment, fileName, relPath " +
            "FROM search_index WHERE rowid = :songId",
    )
    suspend fun get(songId: Long): SearchIndexEntry?

    @Query("SELECT COUNT(*) FROM search_index")
    suspend fun count(): Int

    /** Upsert by docid: removes any existing row of each songId, then inserts [rows]. */
    @Transaction
    suspend fun replace(rows: List<SearchIndexEntry>) {
        if (rows.isEmpty()) return
        deleteByIds(rows.map { it.songId })
        insertAll(rows)
    }
}
