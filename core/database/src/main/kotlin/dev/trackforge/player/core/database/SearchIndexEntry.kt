package dev.trackforge.player.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.PrimaryKey

/**
 * §7 search index (v13): a standalone FTS4 table, `docid` = songs.id. Replaces the v9–v12
 * `songs_fts` contentEntity table, whose Room triggers indexed raw tag text.
 *
 * - [R7-01] `unicode61 "remove_diacritics=1"` on framework SQLite; `remove_diacritics=2` needs
 *   SQLite 3.27 (API 30+) and MUST NOT be used (minSdk 26).
 * - [R7-02] every value is `SearchText.fold` output, so the table holds folded text only; raw
 *   values stay in `songs` / `song_tag_values` for display.
 * - [R7-05]/[R7-06]/[R5-43] the text is the tag-mask-resolved value from `songs_resolved`.
 *
 * Rows are written at runtime only, never by SQL: `SearchIndexMaintainer` (core:data) rebuilds the
 * table once after the migration and is called from every song write path. Every songs row is
 * indexed; missing/excluded/hidden-cue-source/disabled-root filtering stays at query time
 * ([dev.trackforge.player.core.database.dao.SearchDao]), so those flag flips never reindex.
 */
@Fts4(
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    tokenizerArgs = ["remove_diacritics=1"],
)
@Entity(tableName = "search_index")
data class SearchIndexEntry(
    @PrimaryKey @ColumnInfo(name = "rowid") val songId: Long,
    val title: String?,
    val artist: String?,
    val albumArtist: String?,
    val album: String?,
    val genre: String?,
    val composer: String?,
    val comment: String?,
    val fileName: String?,
    val relPath: String?,
)
