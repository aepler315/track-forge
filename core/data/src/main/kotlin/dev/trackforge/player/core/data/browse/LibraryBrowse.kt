package dev.trackforge.player.core.data.browse

import dev.trackforge.player.core.model.CompilationMode
import dev.trackforge.player.core.model.DailyStat
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Song

/** §18.1/§18.2 Artists & Albums browse. Folders own album grouping (§5 compilation rule). */
object LibraryBrowse {

    const val UNKNOWN_ARTIST = "Unknown artist"
    const val VARIOUS_ARTISTS = "Various Artists"

    fun displayArtist(song: Song): String {
        val albumArtist = song.albumArtist?.trim().orEmpty()
        if (albumArtist.isNotEmpty()) return albumArtist
        val artist = song.artist?.trim().orEmpty()
        if (artist.isNotEmpty()) return artist
        return UNKNOWN_ARTIST
    }

    fun albumTitle(song: Song): String? = song.album?.trim()?.takeIf { it.isNotEmpty() }

    fun albumKey(song: Song): AlbumKey? {
        val title = albumTitle(song) ?: return null
        return AlbumKey(folderId = song.folderId, title = title)
    }

    fun playCounts(stats: List<DailyStat>): Map<Long, Int> =
        stats.mapNotNull { stat -> stat.songId?.let { it to stat.plays } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.sum() }

    fun showPerTrackArtists(folder: Folder?, songs: List<Song>): Boolean {
        val artists = songs.map { it.artist?.trim().orEmpty() }.distinct()
        return when (folder?.compilationMode ?: CompilationMode.AUTO) {
            CompilationMode.ALWAYS -> true
            CompilationMode.NEVER -> false
            CompilationMode.AUTO -> artists.size > 1
        }
    }

    fun albumHeaderArtist(songs: List<Song>, @Suppress("UNUSED_PARAMETER") folder: Folder?): String {
        val albumArtists = songs.mapNotNull { it.albumArtist?.trim()?.takeIf { name -> name.isNotEmpty() } }
            .distinct()
        val trackArtists = songs.mapNotNull { it.artist?.trim()?.takeIf { name -> name.isNotEmpty() } }
            .distinct()
        if (trackArtists.size > 1) {
            return albumArtists.singleOrNull() ?: VARIOUS_ARTISTS
        }
        albumArtists.singleOrNull()?.let { return it }
        return trackArtists.singleOrNull()
            ?: songs.firstOrNull()?.let { displayArtist(it) }
            ?: UNKNOWN_ARTIST
    }

    fun orderedTracks(songs: List<Song>): List<Song> =
        songs.sortedWith(
            compareBy<Song> { it.discNo ?: 1 }
                .thenBy { it.trackNo ?: Int.MAX_VALUE }
                .thenBy { (it.title ?: it.fileName).lowercase() },
        )

    fun discGroups(songs: List<Song>): List<DiscGroup> {
        val ordered = orderedTracks(songs)
        val distinctDiscs = ordered.mapNotNull { it.discNo }.distinct()
        if (distinctDiscs.size <= 1) return listOf(DiscGroup(discNo = null, tracks = ordered))
        return ordered.groupBy { it.discNo ?: 1 }.toSortedMap().map { (no, tracks) ->
            DiscGroup(discNo = no, tracks = tracks)
        }
    }

    fun albums(
        songs: List<Song>,
        folders: List<Folder> = emptyList(),
        playCounts: Map<Long, Int> = emptyMap(),
        sort: AlbumSort = AlbumSort.NAME,
    ): List<AlbumRow> {
        val foldersById = folders.associateBy { it.id }
        val rows = songs.mapNotNull { song -> albumKey(song)?.let { it to song } }
            .groupBy({ it.first }, { it.second })
            .map { (key, tracks) ->
                val folder = foldersById[key.folderId]
                AlbumRow(
                    key = key,
                    title = key.title,
                    artist = albumHeaderArtist(tracks, folder),
                    year = tracks.mapNotNull { it.year }.maxOrNull(),
                    songCount = tracks.size,
                    addedAt = tracks.maxOf { it.addedAt },
                    playCount = tracks.sumOf { playCounts[it.id] ?: 0 },
                )
            }
        return sortAlbums(rows, sort)
    }

    fun artists(
        songs: List<Song>,
        folders: List<Folder> = emptyList(),
        playCounts: Map<Long, Int> = emptyMap(),
        sort: ArtistSort = ArtistSort.NAME,
    ): List<ArtistRow> {
        val albumRows = albums(songs, folders, playCounts)
        val albumsByArtist = albumRows.groupBy { it.artist.lowercase() }
        val looseByArtist = songs.filter { albumTitle(it) == null }
            .groupBy { displayArtist(it).lowercase() }
        val rows = (albumsByArtist.keys + looseByArtist.keys).map { key ->
            val theseAlbums = albumsByArtist[key].orEmpty()
            val theseLoose = looseByArtist[key].orEmpty()
            val name = theseAlbums.firstOrNull()?.artist ?: displayArtist(theseLoose.first())
            val albumSongCount = theseAlbums.sumOf { it.songCount }
            ArtistRow(
                name = name,
                albumCount = theseAlbums.size,
                songCount = albumSongCount + theseLoose.size,
                addedAt = (theseAlbums.map { it.addedAt } + theseLoose.map { it.addedAt }).maxOrNull() ?: 0L,
                playCount = theseAlbums.sumOf { it.playCount } + theseLoose.sumOf { playCounts[it.id] ?: 0 },
            )
        }
        return sortArtists(rows, sort)
    }

    fun artistPage(
        songs: List<Song>,
        artistName: String,
        folders: List<Folder> = emptyList(),
        playCounts: Map<Long, Int> = emptyMap(),
    ): ArtistPage {
        val albumRows = albums(songs, folders, playCounts)
            .filter { it.artist.equals(artistName, ignoreCase = true) }
            .let { sortAlbums(it, AlbumSort.YEAR) }
        val songsByKey = songs.mapNotNull { song -> albumKey(song)?.let { it to song } }
            .groupBy({ it.first }, { it.second })
        val loose = songs.filter { albumTitle(it) == null && displayArtist(it).equals(artistName, ignoreCase = true) }
            .let { orderedTracks(it) }
        val albumTrackIds = albumRows.flatMap { row -> orderedTracks(songsByKey[row.key].orEmpty()).map { it.id } }
        return ArtistPage(
            name = albumRows.firstOrNull()?.artist ?: loose.firstOrNull()?.let { displayArtist(it) } ?: artistName,
            albums = albumRows,
            looseSongs = loose,
            allSongIds = albumTrackIds + loose.map { it.id },
        )
    }

    fun albumPage(
        songs: List<Song>,
        key: AlbumKey,
        folders: List<Folder> = emptyList(),
    ): AlbumPage? {
        val tracks = songs.filter { albumKey(it) == key }
        if (tracks.isEmpty()) return null
        val folder = folders.associateBy { it.id }[key.folderId]
        return AlbumPage(
            key = key,
            title = key.title,
            artist = albumHeaderArtist(tracks, folder),
            year = tracks.mapNotNull { it.year }.maxOrNull(),
            showPerTrackArtist = showPerTrackArtists(folder, tracks),
            discs = discGroups(tracks),
        )
    }

    private fun sortArtists(rows: List<ArtistRow>, sort: ArtistSort): List<ArtistRow> = when (sort) {
        ArtistSort.NAME -> rows.sortedBy { it.name.lowercase() }
        ArtistSort.ADDED -> rows.sortedWith(
            compareByDescending<ArtistRow> { it.addedAt }.thenBy { it.name.lowercase() },
        )
        ArtistSort.PLAYED -> rows.sortedWith(
            compareByDescending<ArtistRow> { it.playCount }.thenBy { it.name.lowercase() },
        )
    }

    private fun sortAlbums(rows: List<AlbumRow>, sort: AlbumSort): List<AlbumRow> = when (sort) {
        AlbumSort.NAME -> rows.sortedBy { it.title.lowercase() }
        AlbumSort.ARTIST -> rows.sortedWith(
            compareBy<AlbumRow> { it.artist.lowercase() }.thenBy { it.title.lowercase() },
        )
        AlbumSort.YEAR -> rows.sortedWith(
            compareByDescending<AlbumRow> { it.year ?: Int.MIN_VALUE }.thenBy { it.title.lowercase() },
        )
        AlbumSort.ADDED -> rows.sortedWith(
            compareByDescending<AlbumRow> { it.addedAt }.thenBy { it.title.lowercase() },
        )
        AlbumSort.PLAYED -> rows.sortedWith(
            compareByDescending<AlbumRow> { it.playCount }.thenBy { it.title.lowercase() },
        )
    }
}

data class AlbumKey(val folderId: Long, val title: String)

data class ArtistRow(
    val name: String,
    val albumCount: Int,
    val songCount: Int,
    val addedAt: Long,
    val playCount: Int,
)

data class AlbumRow(
    val key: AlbumKey,
    val title: String,
    val artist: String,
    val year: Int?,
    val songCount: Int,
    val addedAt: Long,
    val playCount: Int,
)

data class ArtistPage(
    val name: String,
    val albums: List<AlbumRow>,
    val looseSongs: List<Song>,
    val allSongIds: List<Long>,
)

data class AlbumPage(
    val key: AlbumKey,
    val title: String,
    val artist: String,
    val year: Int?,
    val showPerTrackArtist: Boolean,
    val discs: List<DiscGroup>,
) {
    val songIds: List<Long> get() = discs.flatMap { disc -> disc.tracks.map { it.id } }
}

data class DiscGroup(val discNo: Int?, val tracks: List<Song>)

enum class ArtistSort(val label: String) {
    NAME("Name"),
    ADDED("Added"),
    PLAYED("Played"),
    ;

    fun next(): ArtistSort = entries[(ordinal + 1) % entries.size]
}

enum class AlbumSort(val label: String) {
    NAME("Name"),
    ARTIST("Artist"),
    YEAR("Year"),
    ADDED("Added"),
    PLAYED("Played"),
    ;

    fun next(): AlbumSort = entries[(ordinal + 1) % entries.size]
}
