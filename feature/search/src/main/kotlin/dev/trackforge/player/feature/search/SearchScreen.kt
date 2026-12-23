package dev.trackforge.player.feature.search

import androidx.compose.runtime.Composable
import dev.trackforge.player.feature.songs.SongsScreen

/**
 * The Search destination (§18.1 [R18.1-01]: Library · Folders · Playlists · Search), its own route
 * and module. It wraps the existing search UI in Songs with the field focused; package C1 moves
 * the search logic and the grouped result sections (§18.1 [R18.1-06]) into this module.
 */
@Composable
fun SearchScreen(onAddMusic: () -> Unit = {}, onPractice: () -> Unit = {}) {
    SongsScreen(onAddMusic = onAddMusic, onPractice = onPractice, focusSearch = true)
}
