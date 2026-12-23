package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ArtResolverTest {

    @Test
    fun `cover star beats any other jpg in the folder`() {
        val got = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = false,
            folderImages = listOf(
                FolderImage("photo.png", "doc://photo.png"),
                FolderImage("cover.jpg", "doc://cover.jpg"),
            ),
        )
        assertThat(got).isEqualTo("doc://cover.jpg")
    }

    @Test
    fun `folder png is used when there is no cover`() {
        val got = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = false,
            folderImages = listOf(
                FolderImage("Folder.PNG", "doc://Folder.PNG"),
                FolderImage("shot.jpg", "doc://shot.jpg"),
            ),
        )
        assertThat(got).isEqualTo("doc://Folder.PNG")
    }

    @Test
    fun `any jpg or png in the folder is the next fallback, sorted by name`() {
        val got = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = false,
            folderImages = listOf(
                FolderImage("z.png", "doc://z.png"),
                FolderImage("a.jpeg", "doc://a.jpeg"),
            ),
        )
        assertThat(got).isEqualTo("doc://a.jpeg")
    }

    @Test
    fun `user-assigned beats embedded and folder images (R15-16)`() {
        val got = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = true,
            folderImages = listOf(FolderImage("cover.png", "doc://cover.png")),
            userAssigned = ArtSource.user("doc://picked.jpg"),
        )
        assertThat(got).isEqualTo(ArtSource.user("doc://picked.jpg"))
    }

    @Test
    fun `embedded beats a named folder image (R15-16)`() {
        val got = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = true,
            folderImages = listOf(FolderImage("cover.png", "doc://cover.png")),
        )
        assertThat(got).isEqualTo(ArtSource.embedded("doc://song.flac"))
    }

    @Test
    fun `no art is the none sentinel, not null`() {
        val got = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = false,
            folderImages = emptyList(),
        )
        assertThat(got).isEqualTo(ArtSource.NONE)
        assertThat(ArtSource.isNone(got)).isTrue()
        assertThat(ArtSource.coilModel(got)).isNull()
        assertThat(ArtSource.coilModel(null)).isNull()
    }

    @Test
    fun `jpeg counts as jpg and COVER is matched case-insensitively`() {
        assertThat(ArtResolver.isImageFile("COVER.JPEG")).isTrue()
        assertThat(ArtResolver.isImageFile("song.flac")).isFalse()
        val got = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = false,
            folderImages = listOf(FolderImage("COVER.JPEG", "doc://COVER.JPEG")),
        )
        assertThat(got).isEqualTo("doc://COVER.JPEG")
    }

    // ---- [R21.3-32] selection corpus, [R15-18], [RA-05], [RA-07] ----

    private fun img(name: String, w: Int? = null, h: Int? = null) = FolderImage(name, "doc://$name", w, h)

    private fun pick(vararg images: FolderImage) = ArtResolver.pickFolderImage(images.toList())?.fileName

    @Test
    fun `front beats back, and back is never a candidate`() {
        assertThat(pick(img("back.jpg", 3000, 3000), img("front.jpg", 500, 500))).isEqualTo("front.jpg")
        assertThat(pick(img("back.jpg", 3000, 3000))).isNull()
    }

    @Test
    fun `excluded stems and dotfiles are not candidates (RA-07)`() {
        for (name in listOf(
            "back.jpg", "CD.png", "disc.jpg", "inlay.jpg", "tray.jpg", "booklet.jpg", "matrix.jpg",
            "AlbumArtSmall.jpg", "AlbumArt_{5FA05D35-A682-4AF6-96F7-0773E42D4D16}_Small.jpg",
            "._front.jpg", ".cover.jpg", "notes.txt", "cover.gif",
        )) {
            assertThat(ArtResolver.isCandidate(name)).isFalse()
        }
        for (name in listOf("cover.webp", "FRONT.JPEG", "booklet 01.jpg", "AlbumArt_Large.jpg", "cd1.jpg")) {
            assertThat(ArtResolver.isCandidate(name)).isTrue()
        }
    }

    @Test
    fun `AlbumArtSmall and AppleDouble files lose to any real image`() {
        assertThat(pick(img("AlbumArtSmall.jpg", 75, 75), img("._front.jpg"), img("scan.png", 10, 10)))
            .isEqualTo("scan.png")
    }

    @Test
    fun `named order is cover, folder, front, albumart, album`() {
        assertThat(pick(img("folder.jpg"), img("cover.png"))).isEqualTo("cover.png")
        assertThat(pick(img("album.jpg"), img("albumart.jpg"), img("front.jpg"))).isEqualTo("front.jpg")
        assertThat(pick(img("album.jpg"), img("AlbumArt.jpg"))).isEqualTo("AlbumArt.jpg")
    }

    @Test
    fun `same named stem ties break by extension order then name`() {
        assertThat(pick(img("cover.webp"), img("cover.png"), img("cover.jpeg"), img("cover.jpg"))).isEqualTo("cover.jpg")
        assertThat(pick(img("cover.webp"), img("cover.png"))).isEqualTo("cover.png")
        assertThat(pick(img("cover.JPG"), img("Cover.jpg"))).isEqualTo("Cover.jpg")
    }

    @Test
    fun `webp is a candidate`() {
        assertThat(ArtResolver.isImageFile("art.WEBP")).isTrue()
        assertThat(pick(img("art.webp", 100, 100))).isEqualTo("art.webp")
    }

    @Test
    fun `a tiny named image beats a large unnamed one`() {
        assertThat(pick(img("scan-huge.png", 4000, 4000), img("folder.jpg", 80, 80))).isEqualTo("folder.jpg")
    }

    @Test
    fun `other tier takes the largest area, ties by name`() {
        assertThat(pick(img("a.jpg", 100, 100), img("z.jpg", 600, 500), img("m.png", 500, 600))).isEqualTo("m.png")
        assertThat(pick(img("b.jpg"), img("a.jpg", 1, 1))).isEqualTo("a.jpg")
    }

    @Test
    fun `multi-disc folder uses the parent cover`() {
        val parent = listOf(img("cover.jpg"))
        assertThat(
            ArtResolver.pickFolderImage(emptyList(), parent, folderName = "CD 2")?.fileName,
        ).isEqualTo("cover.jpg")
        // A scan beside the disc's tracks does not hide the album cover (BN-433)...
        assertThat(
            ArtResolver.pickFolderImage(listOf(img("scan.jpg", 900, 900)), parent, folderName = "Disc1")?.fileName,
        ).isEqualTo("cover.jpg")
        // ...but the disc's own named image wins over the parent's.
        assertThat(
            ArtResolver.pickFolderImage(listOf(img("front.jpg")), parent, folderName = "disk 03")?.fileName,
        ).isEqualTo("front.jpg")
        // With nothing named anywhere, the disc's own image comes first.
        assertThat(
            ArtResolver.pickFolderImage(listOf(img("s.jpg", 1, 1)), listOf(img("p.jpg", 9, 9)), folderName = "cd1")?.fileName,
        ).isEqualTo("s.jpg")
    }

    @Test
    fun `an ordinary folder with candidates never looks at its parent`() {
        val got = ArtResolver.pickFolderImage(
            folderImages = listOf(img("scan.jpg", 10, 10)),
            parentImages = listOf(img("cover.jpg")),
            folderName = "Album",
        )
        assertThat(got?.fileName).isEqualTo("scan.jpg")
    }

    @Test
    fun `a folder with no candidates falls back to its parent`() {
        val got = ArtResolver.pickFolderImage(
            folderImages = listOf(img("back.jpg")),
            parentImages = listOf(img("artist.jpg", 300, 300)),
            folderName = "Album",
        )
        assertThat(got?.fileName).isEqualTo("artist.jpg")
    }

    @Test
    fun `loose songs in an artist folder use that folder, not the library root`() {
        // Root/Artist/song.flac: the artist folder's image applies, the root's never does.
        val got = ArtResolver.pickFolderImage(
            folderImages = listOf(img("artist.jpg", 300, 300)),
            parentImages = listOf(img("cover.jpg")),
            folderName = "Artist",
            parentIsRoot = true,
        )
        assertThat(got?.fileName).isEqualTo("artist.jpg")
        assertThat(
            ArtResolver.pickFolderImage(emptyList(), listOf(img("cover.jpg")), folderName = "Artist", parentIsRoot = true),
        ).isNull()
    }

    @Test
    fun `images in a library root folder are never used`() {
        assertThat(ArtResolver.pickFolderImage(listOf(img("cover.jpg")), folderIsRoot = true)).isNull()
        val resolved = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = false,
            folderImages = listOf(img("cover.jpg")),
            folderIsRoot = true,
        )
        assertThat(resolved).isEqualTo(ArtSource.NONE)
    }

    @Test
    fun `disc folder pattern (RA-05)`() {
        for (name in listOf("CD1", "cd 2", "Disc 10", "DISK3", " disc 1 ")) assertThat(ArtResolver.isDiscFolder(name)).isTrue()
        for (name in listOf("CD", "Disc One", "cd1 bonus", "Discography 2", "1 CD")) assertThat(ArtResolver.isDiscFolder(name)).isFalse()
    }
}
