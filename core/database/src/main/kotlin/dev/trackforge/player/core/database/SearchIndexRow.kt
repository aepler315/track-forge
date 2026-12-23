package dev.trackforge.player.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.PrimaryKey

/**
 * §7 [R7-01], [R7-02]: the search index, one row per song with `rowid` = song id. Every text
 * column holds `SearchText.fold` output of the [SongResolved] values, so it cannot be a Room
 * content table of `songs`: `SearchIndexMaintainer` (`:core:data`) writes it. Variants and stems
 * are not song rows, so they are never in it.
 *
 * `remove_diacritics=2` needs SQLite 3.27 and must not be used (minSdk 26 ships 3.18).
 */
@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61, tokenizerArgs = ["remove_diacritics=1"])
@Entity(tableName = "search_index")
data class SearchIndexRow(
    @PrimaryKey @ColumnInfo(name = "rowid") val songId: Long,
    val title: String,
    val artist: String,
    val albumArtist: String,
    val album: String,
    val genre: String,
    val composer: String,
    val comment: String,
    val fileName: String,
    val relPath: String,
)
