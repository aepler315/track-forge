package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class M3u8FormatTest {

    @Test
    fun `parses extended entries with duration and title`() {
        val content = """
            #EXTM3U
            #EXTINF:212,Avenged Sevenfold - Bat Country
            Artists/Avenged Sevenfold/City Of Evil/04 Bat Country.flac
        """.trimIndent()

        val entries = M3u8Format.parse(content)

        assertThat(entries).hasSize(1)
        assertThat(entries.single()).isEqualTo(
            M3u8Entry(
                relPath = "Artists/Avenged Sevenfold/City Of Evil/04 Bat Country.flac",
                durationSeconds = 212,
                displayTitle = "Avenged Sevenfold - Bat Country",
            ),
        )
    }

    @Test
    fun `parses a basic playlist with no EXTINF metadata`() {
        val content = "Track One.flac\nTrack Two.flac\n"

        val entries = M3u8Format.parse(content)

        assertThat(entries.map { it.relPath }).containsExactly("Track One.flac", "Track Two.flac").inOrder()
        assertThat(entries.all { it.durationSeconds == null && it.displayTitle == null }).isTrue()
    }

    @Test
    fun `blank lines and unrecognized directives are ignored`() {
        val content = """
            #EXTM3U

            #SOME-UNKNOWN-DIRECTIVE
            Track.flac

        """.trimIndent()

        assertThat(M3u8Format.parse(content).map { it.relPath }).containsExactly("Track.flac")
    }

    @Test
    fun `write then parse round-trips entries`() {
        val original = listOf(
            M3u8Entry("A.flac", durationSeconds = 180, displayTitle = "Artist - A"),
            M3u8Entry("B.flac"), // no metadata
        )

        val roundTripped = M3u8Format.parse(M3u8Format.write(original))

        assertThat(roundTripped).containsExactlyElementsIn(original).inOrder()
    }

    @Test
    fun `parse strips a UTF-8 BOM`() {
        val content = "\uFEFF#EXTM3U\nTrack.flac\n"
        assertThat(M3u8Format.parse(content).map { it.relPath }).containsExactly("Track.flac")
    }

    @Test
    fun `playlist name strips m3u8 and m3u extensions`() {
        assertThat(M3u8Format.playlistNameFromFileName("Road Trip.m3u8")).isEqualTo("Road Trip")
        assertThat(M3u8Format.playlistNameFromFileName("mix.M3U")).isEqualTo("mix")
        assertThat(M3u8Format.playlistNameFromFileName("folder/nested.m3u8")).isEqualTo("nested")
        assertThat(M3u8Format.playlistNameFromFileName("   .m3u8")).isEqualTo("Playlist")
    }

    @Test
    fun `export file name is a single safe path segment`() {
        assertThat(M3u8Format.exportFileName("Road Trip")).isEqualTo("Road Trip.m3u8")
        assertThat(M3u8Format.exportFileName("a/b:c")).isEqualTo("a_b_c.m3u8")
        assertThat(M3u8Format.exportFileName("already.m3u8")).isEqualTo("already.m3u8")
        assertThat(M3u8Format.exportFileName("  ")).isEqualTo("Playlist.m3u8")
    }

    // §20.5 [R20-18] / [R20-19] (BN-440)

    @Test
    fun `parse NFC-normalizes paths and titles`() {
        val decomposed = "Cafe\u0301/Beyonce\u0301.flac"
        val parsed = M3u8Format.parse("#EXTINF:10,Beyonce\u0301 - Halo\n$decomposed\n").single()
        assertThat(parsed.relPath).isEqualTo("Caf\u00e9/Beyonc\u00e9.flac")
        assertThat(parsed.displayTitle).isEqualTo("Beyonc\u00e9 - Halo")
    }

    @Test
    fun `parse percent-decodes URL-encoded entries as UTF-8`() {
        assertThat(M3u8Format.parse("Artist/My%20Song.flac").single().relPath).isEqualTo("Artist/My Song.flac")
        assertThat(M3u8Format.parse("Caf%C3%A9.flac").single().relPath).isEqualTo("Caf\u00e9.flac")
        assertThat(M3u8Format.parse("Cafe%CC%81.flac").single().relPath).isEqualTo("Caf\u00e9.flac") // decoded, then NFC
    }

    @Test
    fun `parse keeps plus signs, lone percents and invalid escapes literally`() {
        assertThat(M3u8Format.parse("AC+DC/Back.flac").single().relPath).isEqualTo("AC+DC/Back.flac")
        assertThat(M3u8Format.parse("100% Pure.flac").single().relPath).isEqualTo("100% Pure.flac")
        assertThat(M3u8Format.parse("bad%zzname.flac").single().relPath).isEqualTo("bad%zzname.flac")
        assertThat(M3u8Format.parse("half%C3.flac").single().relPath).isEqualTo("half%C3.flac") // truncated UTF-8
        assertThat(M3u8Format.parse("end%2").single().relPath).isEqualTo("end%2")
    }

    @Test
    fun `write escapes a percent that looks like an escape, so names round-trip`() {
        val original = listOf(M3u8Entry("100%25 Pure.flac"), M3u8Entry("100% Pure.flac"), M3u8Entry("x%41.flac"))
        val text = M3u8Format.write(original)
        assertThat(text).contains("100%2525 Pure.flac")
        assertThat(text).contains("100% Pure.flac")
        assertThat(M3u8Format.parse(text)).isEqualTo(original)
    }

    @Test
    fun `write NFC-normalizes`() {
        val text = M3u8Format.write(listOf(M3u8Entry("Cafe\u0301.flac", 3, "Cafe\u0301")))
        assertThat(text.lines()).containsExactly("#EXTM3U", "#EXTINF:3,Caf\u00e9", "Caf\u00e9.flac", "").inOrder()
    }

    @Test
    fun `export path - single root is root-relative, multi root is label slash relPath`() {
        assertThat(M3u8Format.exportPath("Artist/Album/01 Song.flac", "Music", singleRoot = true)).isEqualTo("Artist/Album/01 Song.flac")
        assertThat(M3u8Format.exportPath("Artist/Album/01 Song.flac", "SD card", singleRoot = false)).isEqualTo("SD card/Artist/Album/01 Song.flac")
        assertThat(M3u8Format.exportPath("Cafe\u0301.flac", "Music", singleRoot = true)).isEqualTo("Caf\u00e9.flac")
    }

    @Test
    fun `export paths decide single-root from the playlist, keep duplicates and order`() {
        val labels = mapOf(1L to "Music", 2L to "SD")
        assertThat(M3u8Format.exportPaths(listOf(1L to "A.flac", 1L to "B.flac", 1L to "A.flac"), labels))
            .containsExactly("A.flac", "B.flac", "A.flac").inOrder()
        assertThat(M3u8Format.exportPaths(listOf(1L to "A.flac", 2L to "B.flac", 1L to "A.flac"), labels))
            .containsExactly("Music/A.flac", "SD/B.flac", "Music/A.flac").inOrder()
        assertThat(M3u8Format.exportPaths(emptyList(), labels)).isEmpty()
    }

    @Test
    fun `extinf title is artist dash title`() {
        assertThat(M3u8Format.extinfTitle("Avenged Sevenfold", "Bat Country")).isEqualTo("Avenged Sevenfold - Bat Country")
        assertThat(M3u8Format.extinfTitle(null, "Bat Country")).isEqualTo("Bat Country")
        assertThat(M3u8Format.extinfTitle(" ", "Bat Country")).isEqualTo("Bat Country")
    }

    @Test
    fun `urls are recognised so the importer can refuse them`() {
        assertThat(M3u8Format.isUrl("http://example.com/a.mp3")).isTrue()
        assertThat(M3u8Format.isUrl("file:///sdcard/Music/a.flac")).isTrue()
        assertThat(M3u8Format.isUrl("Artist/a.flac")).isFalse()
        assertThat(M3u8Format.isUrl("C:\\Music\\a.flac")).isFalse()
    }
}
