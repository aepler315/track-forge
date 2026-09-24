package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TagMaskDerivationTest {

    @Test
    fun `deriveTitle strips a leading track number and separator`() {
        assertThat(TagMaskDerivation.deriveTitle("04 Bat Country")).isEqualTo("Bat Country")
        assertThat(TagMaskDerivation.deriveTitle("04. Bat Country")).isEqualTo("Bat Country")
        assertThat(TagMaskDerivation.deriveTitle("04-Bat Country")).isEqualTo("Bat Country")
        assertThat(TagMaskDerivation.deriveTitle("4_Bat Country")).isEqualTo("Bat Country")
    }

    @Test
    fun `deriveTitle returns the stem unchanged when there is no leading track number`() {
        assertThat(TagMaskDerivation.deriveTitle("Bat Country")).isEqualTo("Bat Country")
    }

    @Test
    fun `deriveTrackNo extracts the leading number`() {
        assertThat(TagMaskDerivation.deriveTrackNo("04 Bat Country")).isEqualTo(4)
        assertThat(TagMaskDerivation.deriveTrackNo("12. Some Song")).isEqualTo(12)
    }

    @Test
    fun `deriveTrackNo is null when there is no leading number`() {
        assertThat(TagMaskDerivation.deriveTrackNo("Bat Country")).isNull()
    }

    @Test
    fun `deriveArtist is the grandparent folder segment`() {
        assertThat(TagMaskDerivation.deriveArtist(listOf("Avenged Sevenfold", "City Of Evil"))).isEqualTo("Avenged Sevenfold")
    }

    @Test
    fun `deriveArtist is null under a flatter tree`() {
        assertThat(TagMaskDerivation.deriveArtist(listOf("City Of Evil"))).isNull()
        assertThat(TagMaskDerivation.deriveArtist(emptyList())).isNull()
    }

    @Test
    fun `deriveAlbum is the immediate containing folder`() {
        assertThat(TagMaskDerivation.deriveAlbum(listOf("Avenged Sevenfold", "City Of Evil"))).isEqualTo("City Of Evil")
        assertThat(TagMaskDerivation.deriveAlbum(listOf("City Of Evil"))).isEqualTo("City Of Evil")
    }

    @Test
    fun `deriveAlbum is null at the tree root`() {
        assertThat(TagMaskDerivation.deriveAlbum(emptyList())).isNull()
    }

    @Test
    fun `deriveYear finds a 19xx or 20xx token in a folder segment`() {
        assertThat(TagMaskDerivation.deriveYear(listOf("Avenged Sevenfold", "City Of Evil (2005)"))).isEqualTo(2005)
        assertThat(TagMaskDerivation.deriveYear(listOf("Avenged Sevenfold (1999)", "City Of Evil"))).isEqualTo(1999)
    }

    @Test
    fun `deriveYear prefers the closest folder segment`() {
        assertThat(TagMaskDerivation.deriveYear(listOf("Avenged Sevenfold (1999)", "City Of Evil (2005)"))).isEqualTo(2005)
    }

    @Test
    fun `deriveYear is null when no segment has a year token`() {
        assertThat(TagMaskDerivation.deriveYear(listOf("Avenged Sevenfold", "City Of Evil"))).isNull()
    }

    @Test
    fun `deriveDiscNo finds a cd or disc token in a folder segment`() {
        assertThat(TagMaskDerivation.deriveDiscNo(listOf("Some Album", "CD2"))).isEqualTo(2)
        assertThat(TagMaskDerivation.deriveDiscNo(listOf("Some Album", "Disc 2"))).isEqualTo(2)
        assertThat(TagMaskDerivation.deriveDiscNo(listOf("Some Album", "Disk 02"))).isEqualTo(2)
    }

    @Test
    fun `deriveDiscNo is null when no segment has a disc token`() {
        assertThat(TagMaskDerivation.deriveDiscNo(listOf("Avenged Sevenfold", "City Of Evil"))).isNull()
    }
}
