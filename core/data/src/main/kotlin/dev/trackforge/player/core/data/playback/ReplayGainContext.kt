package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.data.browse.LibraryBrowse
import dev.trackforge.player.core.model.Song

/**
 * §8.8 [R8.8-01] Smart ReplayGain album context: the playback context is an album, or an
 * adjacent queue item shares the song's §5 album key ([LibraryBrowse.albumKey]: folder + album
 * title). Consumed by [dev.trackforge.player.core.data.output.PlaybackDspBuilder].
 */
internal object ReplayGainContext {

    /**
     * The queue row [songId] plays from: the current row when it holds the song, else the first
     * row after it (a pre-opened next song), else the last earlier row; -1 when the song has no
     * row yet (an auto-continue target before it is materialised).
     */
    fun rowOf(songId: Long, songs: List<Song>, currentIndex: Int): Int {
        if (currentIndex in songs.indices && songs[currentIndex].id == songId) return currentIndex
        val from = (currentIndex + 1).coerceAtLeast(0)
        for (i in from until songs.size) if (songs[i].id == songId) return i
        for (i in (minOf(currentIndex, songs.size) - 1) downTo 0) if (songs[i].id == songId) return i
        return -1
    }

    /**
     * True when [song] (at queue row [index] of [songs]) plays in an album context. A song with
     * no row ([index] < 0) is compared with [previous], the song it follows.
     */
    fun isAlbumContext(
        song: Song,
        contextType: String?,
        songs: List<Song>,
        index: Int,
        previous: Song?,
    ): Boolean {
        if (contextType == PlaybackContext.ALBUM) return true
        val key = LibraryBrowse.albumKey(song) ?: return false
        fun sameAlbum(other: Song?) = other != null && LibraryBrowse.albumKey(other) == key
        if (index in songs.indices) {
            return sameAlbum(songs.getOrNull(index - 1)) || sameAlbum(songs.getOrNull(index + 1))
        }
        return sameAlbum(previous)
    }
}
