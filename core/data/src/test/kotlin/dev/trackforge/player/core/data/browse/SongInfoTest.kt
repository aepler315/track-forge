package dev.trackforge.player.core.data.browse

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

class SongInfoTest {

    @Test
    fun `rows include title artist duration format and path`() {
        val song = Song(
            id = 1,
            folderId = 1,
            normKey = "a/b",
            fileName = "04 Bat Country.flac",
            docUri = "content://songs/4",
            title = "Bat Country",
            artist = "Avenged Sevenfold",
            albumArtist = "Avenged Sevenfold",
            album = "City of Evil",
            durationMs = 312_000,
            codec = "FLAC",
            sampleRate = 96_000,
            bitDepth = 24,
            fileSize = 45_000_000,
        )
        val map = SongInfo.rows(song).toMap()
        assertThat(map["Title"]).isEqualTo("Bat Country")
        assertThat(map["Artist"]).isEqualTo("Avenged Sevenfold")
        assertThat(map["Duration"]).isEqualTo("5:12")
        assertThat(map["Format"]).isEqualTo("FLAC · 24-bit · 96 kHz")
        assertThat(map["File"]).isEqualTo("04 Bat Country.flac")
        assertThat(map["Path"]).isEqualTo("content://songs/4")
        assertThat(map["Size"]).isEqualTo("42.9 MB")
    }

    @Test
    fun `blank optional fields are omitted`() {
        val song = Song(
            id = 2,
            folderId = 1,
            normKey = "x",
            fileName = "clip.wav",
            docUri = "content://x",
            title = null,
            artist = "  ",
            albumArtist = null,
            album = null,
        )
        val labels = SongInfo.rows(song).map { it.first }
        assertThat(labels).doesNotContain("Title")
        assertThat(labels).doesNotContain("Artist")
        assertThat(labels).doesNotContain("Duration")
        assertThat(labels).contains("File")
    }

    @Test
    fun `duration formats hours when needed`() {
        assertThat(SongInfo.formatDuration(3_661_000)).isEqualTo("1:01:01")
        assertThat(SongInfo.formatDuration(0)).isNull()
    }
}
