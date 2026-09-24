package dev.trackforge.player.core.database

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import dev.trackforge.player.core.model.Song

/**
 * §7 FTS index over canonical songs only — variants/stems are not Song rows, so they are
 * structurally absent from search. Room keeps this in sync with the songs table via generated
 * triggers (contentEntity).
 *
 * Deviation from §7 (build note per §0): the spec says `remove_diacritics=2`, but that tokenizer
 * argument needs SQLite 3.27+ and minSdk 26 (Android 8.0) ships 3.18 — using it would crash table
 * creation on the oldest supported devices. Using `remove_diacritics=1` until we bundle a modern
 * SQLite; the behavioral difference is confined to a few rare ligature/double-diacritic cases.
 */
@Fts4(
    contentEntity = Song::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    tokenizerArgs = ["remove_diacritics=1"],
)
@Entity(tableName = "songs_fts")
data class SongFts(
    val title: String?,
    val artist: String?,
    val albumArtist: String?,
    val album: String?,
    val genre: String?,
    val composer: String?,
    val comment: String?,
    val fileName: String,
)
