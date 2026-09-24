package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class LrcParserTest {

    @Test
    fun `parses standard timestamps and sorts lines`() {
        val parsed = LrcParser.parse(
            """
            [ti:Song]
            [00:15.00]Second
            [00:12.50]First
            """.trimIndent(),
        )
        assertThat(parsed.synced).isTrue()
        assertThat(parsed.lines.map { it.text }).containsExactly("First", "Second").inOrder()
        assertThat(parsed.lines[0].startMs).isEqualTo(12_500L)
        assertThat(parsed.lines[1].startMs).isEqualTo(15_000L)
    }

    @Test
    fun `enhanced word timestamps are stripped to the line`() {
        val parsed = LrcParser.parse("[00:10.00] <00:10.15>Hel <00:10.40>lo")
        assertThat(parsed.lines).hasSize(1)
        assertThat(parsed.lines.single().text).isEqualTo("Hel lo")
        assertThat(parsed.lines.single().startMs).isEqualTo(10_000L)
    }

    @Test
    fun `header offset is baked into startMs`() {
        val parsed = LrcParser.parse(
            """
            [offset:500]
            [00:01.00]Hi
            """.trimIndent(),
        )
        assertThat(parsed.lines.single().startMs).isEqualTo(500L)
    }

    @Test
    fun `plain text is unsynced`() {
        val parsed = LrcParser.parse("Hello\nWorld")
        assertThat(parsed.synced).isFalse()
        assertThat(parsed.lines.map { it.text }).containsExactly("Hello", "World").inOrder()
    }

    @Test
    fun `activeIndex is the last line that has started`() {
        val lines = listOf(
            LyricsLine(0, "A"),
            LyricsLine(1_000, "B"),
            LyricsLine(2_000, "C"),
        )
        assertThat(LrcParser.activeIndex(lines, 0, 0, synced = true)).isEqualTo(0)
        assertThat(LrcParser.activeIndex(lines, 1_500, 0, synced = true)).isEqualTo(1)
        assertThat(LrcParser.activeIndex(lines, 2_500, 0, synced = true)).isEqualTo(2)
        assertThat(LrcParser.activeIndex(lines, 1_500, 0, synced = false)).isEqualTo(-1)
        assertThat(LrcParser.activeIndex(lines, 900, 200, synced = true)).isEqualTo(1)
    }
}
