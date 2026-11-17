package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class CueSheetParserTest {

    @Test
    fun `parses classic multi-track sheet with INDEX 01 times`() {
        val sheet = CueSheetParser.parse(
            """
            REM GENRE Rock
            PERFORMER "Avenged Sevenfold"
            TITLE "City Of Evil"
            FILE "City Of Evil.flac" WAVE
              TRACK 01 AUDIO
                TITLE "The Beast and the Harlot"
                PERFORMER "Avenged Sevenfold"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Burn It Down"
                INDEX 01 05:41:30
              TRACK 03 AUDIO
                TITLE "Blinded In Chains"
                INDEX 01 10:40:00
            """.trimIndent(),
        )

        assertThat(sheet.fileName).isEqualTo("City Of Evil.flac")
        assertThat(sheet.performer).isEqualTo("Avenged Sevenfold")
        assertThat(sheet.title).isEqualTo("City Of Evil")
        assertThat(sheet.tracks).hasSize(3)

        assertThat(sheet.tracks[0].title).isEqualTo("The Beast and the Harlot")
        assertThat(sheet.tracks[0].startMs).isEqualTo(0L)
        assertThat(sheet.tracks[0].endMs).isEqualTo(CueSheetParser.parseIndexTime("05:41:30"))

        assertThat(sheet.tracks[1].title).isEqualTo("Burn It Down")
        assertThat(sheet.tracks[1].startMs).isEqualTo(CueSheetParser.parseIndexTime("05:41:30"))
        assertThat(sheet.tracks[1].endMs).isEqualTo(CueSheetParser.parseIndexTime("10:40:00"))

        assertThat(sheet.tracks[2].endMs).isNull()
    }

    @Test
    fun `INDEX time converts CD frames to milliseconds`() {
        // 1:00:00 = 60_000 ms; 00:00:37 = 37/75 s ≈ 493 ms
        assertThat(CueSheetParser.parseIndexTime("01:00:00")).isEqualTo(60_000L)
        assertThat(CueSheetParser.parseIndexTime("00:00:37")).isEqualTo(37_000L / 75L)
        assertThat(CueSheetParser.parseIndexTime("00:00:75")).isNull()
        assertThat(CueSheetParser.parseIndexTime("bad")).isNull()
    }

    @Test
    fun `decodeCueBytes prefers UTF-8 then falls back to windows-1252`() {
        val utf8 = "TITLE \"Café\"".toByteArray(Charsets.UTF_8)
        assertThat(CueSheetParser.decodeCueBytes(utf8)).contains("Café")

        // 0xE9 is é in windows-1252; invalid as a lone UTF-8 sequence mid-latin context.
        val win = byteArrayOf(
            'T'.code.toByte(), 'I'.code.toByte(), 'T'.code.toByte(), 'L'.code.toByte(), 'E'.code.toByte(),
            ' '.code.toByte(), '"'.code.toByte(), 'C'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(),
            0xE9.toByte(), '"'.code.toByte(),
        )
        val decoded = CueSheetParser.decodeCueBytes(win)
        assertThat(decoded).contains("Caf")
    }

    @Test
    fun `a leading BOM does not hide the first command`() {
        val sheet = CueSheetParser.parse(
            "﻿TITLE \"Album\"\nFILE \"a.flac\" WAVE\n  TRACK 01 AUDIO\n    INDEX 01 00:00:00\n",
        )
        assertThat(sheet.title).isEqualTo("Album")
        assertThat(sheet.tracks).hasSize(1)

        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "TITLE \"X\"".toByteArray()
        assertThat(CueSheetParser.decodeCueBytes(bytes)).isEqualTo("TITLE \"X\"")
    }

    @Test
    fun `multi-FILE sheets record each track's FILE and end tracks per file`() {
        val sheet = CueSheetParser.parse(
            """
            FILE "Disc1.flac" WAVE
              TRACK 01 AUDIO
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                INDEX 01 03:00:00
            FILE "Disc2.flac" WAVE
              TRACK 03 AUDIO
                INDEX 01 00:00:00
            """.trimIndent(),
        )
        assertThat(sheet.fileNames).containsExactly("Disc1.flac", "Disc2.flac").inOrder()
        assertThat(sheet.fileName).isEqualTo("Disc1.flac")
        assertThat(sheet.tracks.map { it.fileName }).containsExactly("Disc1.flac", "Disc1.flac", "Disc2.flac").inOrder()
        assertThat(sheet.tracks[0].endMs).isEqualTo(180_000L)
        // Track 02 is the last of Disc1: it ends at that file's end, not at Disc2's 00:00:00.
        assertThat(sheet.tracks[1].endMs).isNull()
        assertThat(sheet.tracks[2].endMs).isNull()
    }
}
