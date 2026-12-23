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

    // ---- [R20-18] export ----

    @Test
    fun `single-root export is root-relative, multi-root is prefixed with the root label`() {
        assertThat(M3u8Format.exportPath("Music", "Artist/Album/01 Song.flac", multiRoot = false))
            .isEqualTo("Artist/Album/01 Song.flac")
        assertThat(M3u8Format.exportPath("Music", "Artist/Album/01 Song.flac", multiRoot = true))
            .isEqualTo("Music/Artist/Album/01 Song.flac")
        assertThat(M3u8Format.exportPath("SD/Card", "a.flac", multiRoot = true)).isEqualTo("SD_Card/a.flac")
        assertThat(M3u8Format.exportPath("", "/a.flac", multiRoot = true)).isEqualTo("a.flac")
    }

    @Test
    fun `export keeps original case and writes NFC`() {
        val decomposed = "Beyonce\u0301/HALO.flac"
        assertThat(M3u8Format.exportPath("R", decomposed, multiRoot = false)).isEqualTo("Beyoncé/HALO.flac")
        val text = M3u8Format.write(listOf(M3u8Entry(decomposed, 261, "Beyonce\u0301 - Halo")))
        assertThat(text).contains("#EXTINF:261,Beyoncé - Halo")
        assertThat(text).contains("Beyoncé/HALO.flac")
    }

    @Test
    fun `extinf is artist - title with whole seconds`() {
        assertThat(M3u8Format.extInfTitle("Tool", "Lateralus")).isEqualTo("Tool - Lateralus")
        assertThat(M3u8Format.extInfTitle(null, "Lateralus")).isEqualTo("Lateralus")
        assertThat(M3u8Format.extInfTitle("  ", "Lateralus")).isEqualTo("Lateralus")
        assertThat(M3u8Format.extInfSeconds(562_499)).isEqualTo(562)
        assertThat(M3u8Format.extInfSeconds(562_500)).isEqualTo(563)
        assertThat(M3u8Format.extInfSeconds(null)).isNull()
        assertThat(M3u8Format.extInfSeconds(0)).isNull()
    }

    @Test
    fun `duplicates are kept on write`() {
        val entries = listOf(M3u8Entry("a.flac"), M3u8Entry("a.flac"))
        assertThat(M3u8Format.parse(M3u8Format.write(entries))).isEqualTo(entries)
    }

    // ---- [R20-19] import ----

    @Test
    fun `url-encoded entries are decoded, literal form first`() {
        assertThat(M3u8Format.importPathCandidates("Artist/My%20Song%20%28Live%29.flac"))
            .containsExactly("Artist/My%20Song%20%28Live%29.flac", "Artist/My Song (Live).flac").inOrder()
        assertThat(M3u8Format.importPathCandidates("Bj%C3%B6rk/J%C3%B3ga.flac")).contains("Björk/Jóga.flac")
    }

    @Test
    fun `a literal percent sign is not an escape`() {
        assertThat(M3u8Format.importPathCandidates("100% Pure.flac")).containsExactly("100% Pure.flac")
        assertThat(M3u8Format.importPathCandidates("50%.flac")).containsExactly("50%.flac")
        assertThat(M3u8Format.importPathCandidates("bad%FFutf8.flac")).containsExactly("bad%FFutf8.flac")
        assertThat(M3u8Format.percentDecode("a+b")).isNull()
        assertThat(M3u8Format.percentDecode("a%2Bb+c")).isEqualTo("a+b+c")
    }

    @Test
    fun `import paths are NFC with forward slashes and no leading dot segment`() {
        assertThat(M3u8Format.importPathCandidates(".\\Artist\\Album\\Song.flac")).containsExactly("Artist/Album/Song.flac")
        assertThat(M3u8Format.importPathCandidates("Beyonce\u0301/Halo.flac")).containsExactly("Beyoncé/Halo.flac")
        assertThat(M3u8Format.importPathCandidates("C:\\Music\\a.flac")).containsExactly("C:/Music/a.flac")
    }

    @Test
    fun `file urls are decoded and other urls never resolve`() {
        assertThat(M3u8Format.importPathCandidates("file:///storage/emulated/0/Music/My%20Song.flac"))
            .containsExactly("/storage/emulated/0/Music/My Song.flac", "/storage/emulated/0/Music/My%20Song.flac").inOrder()
        assertThat(M3u8Format.importPathCandidates("https://example.com/stream.mp3")).isEmpty()
        assertThat(M3u8Format.importPathCandidates("content://media/external/audio/1")).isEmpty()
        assertThat(M3u8Format.importPathCandidates("   ")).isEmpty()
    }
}
