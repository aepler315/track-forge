package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ArtResolverTest {

    @Test
    fun `embedded wins over cover and user-assigned`() {
        val got = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = true,
            folderImages = listOf(FolderImage("cover.jpg", "doc://cover.jpg")),
            userAssigned = ArtSource.user("doc://user.jpg"),
        )
        assertThat(got).isEqualTo(ArtSource.embedded("doc://song.flac"))
    }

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
    fun `user-assigned is last and only used when nothing local exists`() {
        val none = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = false,
            folderImages = emptyList(),
            userAssigned = ArtSource.user("doc://picked.jpg"),
        )
        assertThat(none).isEqualTo(ArtSource.user("doc://picked.jpg"))

        val coverWins = ArtResolver.resolve(
            audioDocUri = "doc://song.flac",
            hasEmbeddedArt = false,
            folderImages = listOf(FolderImage("cover.png", "doc://cover.png")),
            userAssigned = ArtSource.user("doc://picked.jpg"),
        )
        assertThat(coverWins).isEqualTo("doc://cover.png")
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
}
