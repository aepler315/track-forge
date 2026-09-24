package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MusicBrainzRecordingParserTest {

    @Test
    fun `parses recording title artist album and year`() {
        val json = """
            {
              "recordings": [
                {
                  "title": "The Black",
                  "artist-credit": [{ "name": "Asking Alexandria" }],
                  "releases": [{
                    "title": "From Death to Destiny",
                    "date": "2013-08-06",
                    "artist-credit": [{ "name": "Asking Alexandria" }]
                  }]
                }
              ]
            }
        """.trimIndent()
        val got = MusicBrainzRecordingParser.parse(json)
        assertThat(got).hasSize(1)
        val c = got.single()
        assertThat(c.title).isEqualTo("The Black")
        assertThat(c.artist).isEqualTo("Asking Alexandria")
        assertThat(c.album).isEqualTo("From Death to Destiny")
        assertThat(c.albumArtist).isEqualTo("Asking Alexandria")
        assertThat(c.year).isEqualTo(2013)
        assertThat(c.source).isEqualTo("musicbrainz")
    }

    @Test
    fun `garbage json yields no candidates`() {
        assertThat(MusicBrainzRecordingParser.parse("not json")).isEmpty()
        assertThat(MusicBrainzRecordingParser.parse("{}")).isEmpty()
    }
}
