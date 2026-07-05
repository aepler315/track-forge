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
}
