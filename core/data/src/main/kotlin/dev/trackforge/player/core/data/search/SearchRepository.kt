package dev.trackforge.player.core.data.search

import dev.trackforge.player.core.model.Song

/**
 * §7 search, M1 slice: songs only, strict tier ranking plus a Damerau-Levenshtein fuzzy fallback.
 * Albums/artists/playlists/folders result groups and play-count tie-breaking (no play events are
 * captured yet) are later milestones — the tier order, fuzzy fallback, and folder exclusions are
 * the load-bearing discipline and are implemented now.
 */
interface SearchRepository {
    suspend fun searchSongs(query: String): List<Song>
}
