package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * §15 [R15-16] precedence, [R15-18] folder selection, Appendix A [RA-05] / [RA-07], and the
 * §21.3 [R21.3-32] selection corpus (BN-436). The "replace cover.jpg then quick scan" half of
 * R21.3-32 is a scanner test, not covered here.
 */
class ArtResolverTest {

    private val song = "doc://song.flac"

    /** Album folder at depth 2 (Artist/Album), images in it. */
    private fun albumImg(name: String, w: Int = 0, h: Int = 0) = ArtCandidate(name, "doc://Artist/Album/$name", folderDepth = 2, width = w, height = h)

    private fun pick(candidates: List<ArtCandidate>, depth: Int = 2, folder: String = "Album"): String? =
        ArtResolver.selectFolderImage(candidates, depth, folder)?.docUri

    // --- precedence (R15-16) ---

    @Test
    fun `user-assigned beats embedded beats folder images`() {
        val cover = listOf(albumImg("cover.jpg"))
        assertThat(
            ArtResolver.resolve(song, hasEmbeddedArt = true, candidates = cover, songFolderDepth = 2, songFolderName = "Album", userAssigned = ArtSource.user("doc://picked.jpg")),
        ).isEqualTo(ArtSource.user("doc://picked.jpg"))
        assertThat(
            ArtResolver.resolve(song, hasEmbeddedArt = true, candidates = cover, songFolderDepth = 2, songFolderName = "Album"),
        ).isEqualTo(ArtSource.embedded(song))
        assertThat(
            ArtResolver.resolve(song, hasEmbeddedArt = false, candidates = cover, songFolderDepth = 2, songFolderName = "Album"),
        ).isEqualTo("doc://Artist/Album/cover.jpg")
    }

    @Test
    fun `a non-user art source string is not treated as user-assigned`() {
        val got = ArtResolver.resolve(song, hasEmbeddedArt = true, candidates = emptyList(), songFolderDepth = 2, songFolderName = "Album", userAssigned = "doc://folder.jpg")
        assertThat(got).isEqualTo(ArtSource.embedded(song))
    }

    @Test
    fun `no art is the none sentinel, not null`() {
        val got = ArtResolver.resolve(song, hasEmbeddedArt = false, candidates = emptyList(), songFolderDepth = 2, songFolderName = "Album")
        assertThat(got).isEqualTo(ArtSource.NONE)
        assertThat(ArtSource.isNone(got)).isTrue()
        assertThat(ArtSource.coilModel(got)).isNull()
        assertThat(ArtSource.coilModel(null)).isNull()
    }

    // --- candidates (RA-07) ---

    @Test
    fun `jpg jpeg png and webp are candidates, case-insensitively`() {
        assertThat(ArtResolver.isImageFile("COVER.JPEG")).isTrue()
        assertThat(ArtResolver.isImageFile("cover.WebP")).isTrue()
        assertThat(ArtResolver.isImageFile("song.flac")).isFalse()
        assertThat(ArtResolver.isImageFile("cover.gif")).isFalse()
        assertThat(pick(listOf(albumImg("cover.webp")))).isEqualTo("doc://Artist/Album/cover.webp")
    }

    @Test
    fun `dotfiles and AppleDouble files are excluded`() {
        assertThat(ArtResolver.isCandidate("._front.jpg")).isFalse()
        assertThat(ArtResolver.isCandidate(".cover.jpg")).isFalse()
        assertThat(pick(listOf(albumImg("._front.jpg"), albumImg("scan.png")))).isEqualTo("doc://Artist/Album/scan.png")
    }

    @Test
    fun `excluded stems never win, and only whole stems are excluded`() {
        listOf("back.jpg", "CD.png", "disc.jpg", "inlay.jpg", "tray.jpg", "booklet.png", "matrix.jpg", "AlbumArtSmall.jpg", "AlbumArt_{ABC-123}_Small.jpg")
            .forEach { assertThat(ArtResolver.isCandidate(it)).isFalse() }
        listOf("backstage.jpg", "cd1.jpg", "AlbumArt_{ABC-123}_Large.jpg", "front.jpg").forEach { assertThat(ArtResolver.isCandidate(it)).isTrue() }
    }

    // --- named tier ---

    @Test
    fun `front beats back`() {
        assertThat(pick(listOf(albumImg("back.jpg", 3000, 3000), albumImg("front.jpg", 100, 100)))).isEqualTo("doc://Artist/Album/front.jpg")
    }

    @Test
    fun `named order is cover, folder, front, albumart, album`() {
        val all = listOf("album.jpg", "albumart.jpg", "front.jpg", "folder.jpg", "cover.png").map { albumImg(it) }
        assertThat(pick(all)).isEqualTo("doc://Artist/Album/cover.png")
        assertThat(pick(all.drop(0).filterNot { it.fileName.startsWith("cover") })).isEqualTo("doc://Artist/Album/folder.jpg")
        assertThat(pick(listOf(albumImg("album.jpg"), albumImg("albumart.jpg")))).isEqualTo("doc://Artist/Album/albumart.jpg")
        assertThat(pick(listOf(albumImg("Album.JPG"), albumImg("x.png", 5000, 5000)))).isEqualTo("doc://Artist/Album/Album.JPG")
    }

    @Test
    fun `cover png beats folder jpg (stem order before extension)`() {
        assertThat(pick(listOf(albumImg("folder.jpg"), albumImg("cover.png")))).isEqualTo("doc://Artist/Album/cover.png")
    }

    @Test
    fun `same stem ties break by extension order jpg, jpeg, png, webp`() {
        assertThat(pick(listOf(albumImg("cover.webp"), albumImg("cover.png"), albumImg("cover.jpeg")))).isEqualTo("doc://Artist/Album/cover.jpeg")
        assertThat(pick(listOf(albumImg("cover.webp"), albumImg("cover.jpg")))).isEqualTo("doc://Artist/Album/cover.jpg")
    }

    @Test
    fun `AlbumArtSmall is skipped in favour of an unnamed image`() {
        assertThat(pick(listOf(albumImg("AlbumArtSmall.jpg", 75, 75), albumImg("scan01.jpg", 1200, 1200)))).isEqualTo("doc://Artist/Album/scan01.jpg")
    }

    // --- other tier ---

    @Test
    fun `large unnamed loses to tiny named`() {
        assertThat(pick(listOf(albumImg("IMG_4032.jpg", 4000, 4000), albumImg("folder.jpg", 50, 50)))).isEqualTo("doc://Artist/Album/folder.jpg")
    }

    @Test
    fun `other tier picks the largest area, ties by name, unknown size is area zero`() {
        assertThat(pick(listOf(albumImg("a.jpg", 300, 300), albumImg("b.jpg", 1000, 900), albumImg("c.jpg")))).isEqualTo("doc://Artist/Album/b.jpg")
        assertThat(pick(listOf(albumImg("z.png", 500, 500), albumImg("m.png", 500, 500)))).isEqualTo("doc://Artist/Album/m.png")
        assertThat(pick(listOf(albumImg("z.png"), albumImg("a.jpeg")))).isEqualTo("doc://Artist/Album/a.jpeg")
    }

    // --- scope (RA-05) ---

    @Test
    fun `multi-disc - a disc folder uses the parent album cover`() {
        val parentCover = ArtCandidate("cover.jpg", "doc://Artist/Album/cover.jpg", folderDepth = 2)
        val discScan = ArtCandidate("scan.jpg", "doc://Artist/Album/CD1/scan.jpg", folderDepth = 3, width = 2000, height = 2000)
        // Disc folder: parent in scope even though the disc folder has an image; named beats other.
        assertThat(pick(listOf(parentCover, discScan), depth = 3, folder = "CD1")).isEqualTo("doc://Artist/Album/cover.jpg")
        assertThat(pick(listOf(parentCover), depth = 3, folder = "Disc 2")).isEqualTo("doc://Artist/Album/cover.jpg")
        assertThat(pick(listOf(parentCover), depth = 3, folder = "disk3")).isEqualTo("doc://Artist/Album/cover.jpg")
    }

    @Test
    fun `within a tier the song folder wins over the parent`() {
        val parentCover = ArtCandidate("cover.jpg", "doc://Artist/Album/cover.jpg", folderDepth = 2)
        val discCover = ArtCandidate("cover.jpg", "doc://Artist/Album/CD1/cover.jpg", folderDepth = 3)
        assertThat(pick(listOf(parentCover, discCover), depth = 3, folder = "CD1")).isEqualTo("doc://Artist/Album/CD1/cover.jpg")
    }

    @Test
    fun `a non-disc folder with its own candidates ignores the parent`() {
        val parentCover = ArtCandidate("cover.jpg", "doc://Artist/cover.jpg", folderDepth = 1)
        val own = albumImg("scan.jpg", 10, 10)
        assertThat(pick(listOf(parentCover, own))).isEqualTo("doc://Artist/Album/scan.jpg")
    }

    @Test
    fun `a folder with no usable candidates falls back to the parent`() {
        val parentCover = ArtCandidate("folder.jpg", "doc://Artist/folder.jpg", folderDepth = 1)
        // Only excluded / dotfile images in the album folder: it counts as having none.
        assertThat(pick(listOf(parentCover, albumImg("back.jpg"), albumImg("._cover.jpg")))).isEqualTo("doc://Artist/folder.jpg")
    }

    @Test
    fun `loose songs in an artist folder use the artist folder image, never the root`() {
        val artistImg = ArtCandidate("artist.jpg", "doc://Artist/artist.jpg", folderDepth = 1, width = 800, height = 800)
        val rootCover = ArtCandidate("cover.jpg", "doc://cover.jpg", folderDepth = 0)
        assertThat(pick(listOf(artistImg, rootCover), depth = 1, folder = "Artist")).isEqualTo("doc://Artist/artist.jpg")
        // Nothing in the artist folder: the parent is the root, which is never used.
        assertThat(pick(listOf(rootCover), depth = 1, folder = "Artist")).isNull()
        // Songs in the root folder itself never use root images.
        assertThat(pick(listOf(rootCover), depth = 0, folder = "")).isNull()
    }

    @Test
    fun `disc folder directly under the root does not reach the root`() {
        val rootCover = ArtCandidate("cover.jpg", "doc://cover.jpg", folderDepth = 0)
        assertThat(pick(listOf(rootCover), depth = 1, folder = "CD1")).isNull()
    }

    @Test
    fun `disc pattern is casefolded and anchored`() {
        listOf("CD1", "cd 2", "Disc 10", "DISK3").forEach { assertThat(ArtResolver.isDiscFolder(it)).isTrue() }
        listOf("CD", "Discography", "Disc One", "My CD1").forEach { assertThat(ArtResolver.isDiscFolder(it)).isFalse() }
    }

    // --- legacy overload (M1 FolderScanner) ---

    @Test
    fun `legacy overload applies the current precedence to song-folder images`() {
        val images = listOf(FolderImage("photo.png", "doc://photo.png"), FolderImage("cover.jpg", "doc://cover.jpg"), FolderImage("._cover.jpg", "doc://._cover.jpg"))
        assertThat(ArtResolver.resolve(song, false, images)).isEqualTo("doc://cover.jpg")
        assertThat(ArtResolver.resolve(song, true, images)).isEqualTo(ArtSource.embedded(song))
        assertThat(ArtResolver.resolve(song, true, images, ArtSource.user("doc://picked.jpg"))).isEqualTo(ArtSource.user("doc://picked.jpg"))
        assertThat(ArtResolver.resolve(song, false, listOf(FolderImage("back.jpg", "doc://back.jpg")))).isEqualTo(ArtSource.NONE)
        assertThat(ArtResolver.resolve(song, false, listOf(FolderImage("z.png", "doc://z.png"), FolderImage("a.jpeg", "doc://a.jpeg")))).isEqualTo("doc://a.jpeg")
    }
}
