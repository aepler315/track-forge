package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class LrclibParserTest {

    @Test
    fun `prefers synced lyrics over plain`() {
        val got = LrclibParser.parse(
            """{"syncedLyrics":"[00:01.00]Hi","plainLyrics":"Hi"}""",
        )
        assertThat(got!!.synced).isTrue()
        assertThat(got.body).contains("[00:01.00]")
    }

    @Test
    fun `falls back to plain lyrics`() {
        val got = LrclibParser.parse("""{"plainLyrics":"Hello\nWorld","syncedLyrics":null}""")
        assertThat(got!!.synced).isFalse()
        assertThat(got.body).contains("Hello")
    }

    @Test
    fun `empty payload is null`() {
        assertThat(LrclibParser.parse("{}")).isNull()
        assertThat(LrclibParser.parse("nope")).isNull()
    }
}
