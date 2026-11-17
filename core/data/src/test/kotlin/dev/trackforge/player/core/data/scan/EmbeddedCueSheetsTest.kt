package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §5 R5-34 / §21.3 cue suite: embedded cue → CueSheet. */
class EmbeddedCueSheetsTest {

    @Test
    fun `block tracks give exact starts and chained ends`() {
        val sheet = EmbeddedCueSheets.toCueSheet(EmbeddedCue(blockTracks = listOf(1 to 0L, 2 to 61_000L, 3 to 125_133L)))!!
        assertThat(sheet.tracks.map { it.number }).containsExactly(1, 2, 3).inOrder()
        assertThat(sheet.tracks.map { it.startMs }).containsExactly(0L, 61_000L, 125_133L).inOrder()
        assertThat(sheet.tracks.map { it.endMs }).containsExactly(61_000L, 125_133L, null).inOrder()
        assertThat(sheet.tracks.all { it.title == null }).isTrue()
        assertThat(sheet.fileNames).isEmpty()
    }

    @Test
    fun `a CUESHEET tag next to the block contributes titles but not timings`() {
        val text = """
            PERFORMER "Band"
            TITLE "Live"
            FILE "whatever.wav" WAVE
              TRACK 01 AUDIO
                TITLE "Opener"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Closer"
                PERFORMER "Guest"
                INDEX 01 01:00:00
        """.trimIndent()
        val sheet = EmbeddedCueSheets.toCueSheet(EmbeddedCue(blockTracks = listOf(1 to 0L, 2 to 60_013L), text = text))!!
        assertThat(sheet.title).isEqualTo("Live")
        assertThat(sheet.performer).isEqualTo("Band")
        assertThat(sheet.tracks.map { it.title }).containsExactly("Opener", "Closer").inOrder()
        assertThat(sheet.tracks.map { it.performer }).containsExactly("Band", "Guest").inOrder()
        // Block timing wins (sample-exact), not the text's 60 000 ms.
        assertThat(sheet.tracks[1].startMs).isEqualTo(60_013L)
    }

    @Test
    fun `a CUESHEET tag alone is parsed and its FILE line ignored`() {
        val text = "FILE \"other.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nINDEX 01 00:30:00\n"
        val sheet = EmbeddedCueSheets.toCueSheet(EmbeddedCue(text = text))!!
        assertThat(sheet.fileName).isNull()
        assertThat(sheet.fileNames).isEmpty()
        assertThat(sheet.tracks.map { it.startMs }).containsExactly(0L, 30_000L).inOrder()
        assertThat(sheet.tracks[0].endMs).isEqualTo(30_000L)
        assertThat(sheet.tracks.all { it.fileName == null }).isTrue()
    }

    @Test
    fun `an embedded multi-FILE sheet, garbage or nothing yields no sheet`() {
        val multi = "FILE \"a.wav\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00\nFILE \"b.wav\" WAVE\nTRACK 02 AUDIO\nINDEX 01 00:00:00\n"
        assertThat(EmbeddedCueSheets.toCueSheet(EmbeddedCue(text = multi))).isNull()
        assertThat(EmbeddedCueSheets.toCueSheet(EmbeddedCue(text = "not a cue sheet"))).isNull()
        assertThat(EmbeddedCueSheets.toCueSheet(EmbeddedCue())).isNull()
        assertThat(EmbeddedCueSheets.toCueSheet(null)).isNull()
    }
}
