package dev.trackforge.player.core.data.browse

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.CompilationMode
import dev.trackforge.player.core.model.DailyStat
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

class LibraryBrowseTest {

    @Test
    fun `albumArtist wins over artist for grouping`() {
        val songs = listOf(
            song(1, artist = "Track", albumArtist = "A7X", album = "City of Evil"),
            song(2, artist = "Track", albumArtist = "A7X", album = "City of Evil"),
        )
        val artists = LibraryBrowse.artists(songs)
        assertThat(artists.map { it.name }).containsExactly("A7X")
        assertThat(LibraryBrowse.albums(songs).single().artist).isEqualTo("A7X")
    }

    @Test
    fun `blank tags become unknown artist`() {
        val songs = listOf(song(1, artist = null, albumArtist = "  ", album = "Solo"))
        assertThat(LibraryBrowse.artists(songs).single().name).isEqualTo(LibraryBrowse.UNKNOWN_ARTIST)
    }

    @Test
    fun `same album title in different folders stays two albums`() {
        val songs = listOf(
            song(1, folderId = 1, album = "Greatest Hits", artist = "A"),
            song(2, folderId = 2, album = "Greatest Hits", artist = "B"),
        )
        val albums = LibraryBrowse.albums(songs)
        assertThat(albums).hasSize(2)
        assertThat(albums.map { it.artist }).containsExactly("A", "B")
    }

    @Test
    fun `compilation folder with mismatched artists stays one album`() {
        val folder = folder(id = 10, mode = CompilationMode.AUTO)
        val songs = listOf(
            song(1, folderId = 10, artist = "Ann", albumArtist = "Various Artists", album = "Mix"),
            song(2, folderId = 10, artist = "Bob", albumArtist = "Various Artists", album = "Mix"),
        )
        val albums = LibraryBrowse.albums(songs, listOf(folder))
        assertThat(albums).hasSize(1)
        assertThat(albums.single().artist).isEqualTo("Various Artists")
        assertThat(albums.single().songCount).isEqualTo(2)
        val page = LibraryBrowse.albumPage(songs, albums.single().key, listOf(folder))!!
        assertThat(page.showPerTrackArtist).isTrue()
    }

    @Test
    fun `loose files with no album tag sit on the artist page not the albums tab`() {
        val songs = listOf(
            song(1, artist = "A7X", album = "City of Evil", folderId = 2),
            song(2, artist = "A7X", album = null, folderId = 1, title = "Loose"),
        )
        val folders = listOf(folder(id = 1), folder(id = 2))
        assertThat(LibraryBrowse.albums(songs, folders)).hasSize(1)
        val page = LibraryBrowse.artistPage(songs, "A7X", folders)
        assertThat(page.albums.map { it.title }).containsExactly("City of Evil")
        assertThat(page.looseSongs.map { it.title }).containsExactly("Loose")
        assertThat(page.allSongIds).containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun `AUTO without albumArtist labels mismatched tracks Various Artists`() {
        val folder = folder(id = 1, mode = CompilationMode.AUTO)
        val songs = listOf(
            song(1, artist = "Ann", albumArtist = null, album = "Mix"),
            song(2, artist = "Bob", albumArtist = null, album = "Mix"),
        )
        val album = LibraryBrowse.albums(songs, listOf(folder)).single()
        assertThat(album.artist).isEqualTo(LibraryBrowse.VARIOUS_ARTISTS)
        assertThat(LibraryBrowse.showPerTrackArtists(folder, songs)).isTrue()
    }

    @Test
    fun `NEVER hides per-track artists even when tags mismatch`() {
        val folder = folder(id = 1, mode = CompilationMode.NEVER)
        val songs = listOf(
            song(1, artist = "Ann", albumArtist = "VA", album = "Mix"),
            song(2, artist = "Bob", albumArtist = "VA", album = "Mix"),
        )
        assertThat(LibraryBrowse.showPerTrackArtists(folder, songs)).isFalse()
        assertThat(LibraryBrowse.albumHeaderArtist(songs, folder)).isEqualTo("VA")
    }

    @Test
    fun `ALWAYS shows per-track artists even when they match`() {
        val folder = folder(id = 1, mode = CompilationMode.ALWAYS)
        val songs = listOf(
            song(1, artist = "A7X", album = "COE"),
            song(2, artist = "A7X", album = "COE"),
        )
        assertThat(LibraryBrowse.showPerTrackArtists(folder, songs)).isTrue()
        assertThat(LibraryBrowse.albumHeaderArtist(songs, folder)).isEqualTo("A7X")
    }

    @Test
    fun `multiple discs group under headers in disc then track order`() {
        val songs = listOf(
            song(1, album = "Live", discNo = 2, trackNo = 1, title = "B2"),
            song(2, album = "Live", discNo = 1, trackNo = 2, title = "A2"),
            song(3, album = "Live", discNo = 1, trackNo = 1, title = "A1"),
        )
        val groups = LibraryBrowse.discGroups(songs)
        assertThat(groups.map { it.discNo }).containsExactly(1, 2).inOrder()
        assertThat(groups[0].tracks.map { it.title }).containsExactly("A1", "A2").inOrder()
        assertThat(groups[1].tracks.map { it.title }).containsExactly("B2")
    }

    @Test
    fun `single disc or missing disc numbers skip headers`() {
        val oneDisc = listOf(
            song(1, album = "A", discNo = 1, trackNo = 2, title = "B"),
            song(2, album = "A", discNo = 1, trackNo = 1, title = "A"),
        )
        assertThat(LibraryBrowse.discGroups(oneDisc).single().discNo).isNull()
        assertThat(LibraryBrowse.discGroups(oneDisc).single().tracks.map { it.title })
            .containsExactly("A", "B").inOrder()

        val none = listOf(song(1, album = "A", title = "Z"), song(2, album = "A", title = "A"))
        assertThat(LibraryBrowse.discGroups(none).single().discNo).isNull()
        assertThat(LibraryBrowse.discGroups(none).single().tracks.map { it.title })
            .containsExactly("A", "Z").inOrder()
    }

    @Test
    fun `artists sort by play count then name`() {
        val songs = listOf(
            song(1, artist = "Zebra", album = "Z"),
            song(2, artist = "Alpha", album = "A"),
            song(3, artist = "Beta", album = "B"),
        )
        val counts = mapOf(1L to 10, 2L to 10, 3L to 1)
        val names = LibraryBrowse.artists(songs, playCounts = counts, sort = ArtistSort.PLAYED)
            .map { it.name }
        assertThat(names).containsExactly("Alpha", "Zebra", "Beta").inOrder()
    }

    @Test
    fun `albums sort by year nulls last`() {
        val songs = listOf(
            song(1, album = "New", artist = "A", year = 2020),
            song(2, album = "Old", artist = "A", year = 1999),
            song(3, album = "Unknown", artist = "A", year = null),
        )
        val titles = LibraryBrowse.albums(songs, sort = AlbumSort.YEAR).map { it.title }
        assertThat(titles).containsExactly("New", "Old", "Unknown").inOrder()
    }

    @Test
    fun `play counts skip global rollup rows`() {
        val counts = LibraryBrowse.playCounts(
            listOf(
                DailyStat(date = "2026-01-01", songId = 1, plays = 3, msListened = 1, skips = 0),
                DailyStat(date = "2026-01-01", songId = null, plays = 99, msListened = 1, skips = 0),
                DailyStat(date = "2026-01-02", songId = 1, plays = 2, msListened = 1, skips = 0),
            ),
        )
        assertThat(counts).containsExactly(1L, 5)
    }

    @Test
    fun `album year is the latest track year`() {
        val songs = listOf(
            song(1, album = "COE", artist = "A", year = 2005),
            song(2, album = "COE", artist = "A", year = 2004),
        )
        assertThat(LibraryBrowse.albums(songs).single().year).isEqualTo(2005)
    }

    private fun folder(id: Long, mode: CompilationMode = CompilationMode.AUTO) = Folder(
        id = id,
        rootId = 1,
        relPath = "artist/album",
        compilationMode = mode,
    )

    private fun song(
        id: Long,
        folderId: Long = 1,
        artist: String? = "Artist",
        albumArtist: String? = null,
        album: String? = "Album",
        title: String? = "Song $id",
        trackNo: Int? = null,
        discNo: Int? = null,
        year: Int? = null,
        addedAt: Long = 0,
    ) = Song(
        id = id,
        folderId = folderId,
        normKey = "k/$id",
        fileName = "s$id.flac",
        docUri = "content://$id",
        title = title,
        artist = artist,
        albumArtist = albumArtist,
        album = album,
        trackNo = trackNo,
        discNo = discNo,
        year = year,
        addedAt = addedAt,
    )
}
