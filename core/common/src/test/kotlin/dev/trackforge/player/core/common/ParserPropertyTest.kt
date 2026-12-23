package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * Kotlin side of [R21.3-50]: seeded random-input tests for the LRC and m3u8 parsers. They check
 * that hostile text never throws and that the structural promises hold. Fixed seeds keep a
 * failure reproducible. (Native libFuzzer targets are a separate gate, BN-434.)
 */
class ParserPropertyTest {

    private val fragments = listOf(
        "[", "]", "[00:", "[00:12.34]", "[1:02]", "[999:59.999]", "[12:34:56]", "[offset:", "[offset:+250]",
        "[offset:-99999999999999999999]", "[ar:Artist]", "<00:01.00>", "<", ">", ":", ".", "-", "+", " ", "\t",
        "\n", "\r\n", "\r", "\uFEFF", "#EXTM3U", "#EXTINF:", "#EXTINF:12,", "#EXTINF:-1,Artist - Title", "#",
        ",", "%", "%20", "%ZZ", "%E2%82", "/", "\\", "..", "./", "file://", "http://", "C:", "é", "e\u0301",
        "\u0000", "\uD83C\uDFB5", "\uD83C", "東京", "a", "Song.flac", "9".repeat(40), "lyrics text",
    )

    private fun randomText(random: Random): String = buildString {
        repeat(random.nextInt(0, 40)) {
            if (random.nextInt(10) == 0) append(random.nextInt(0, 0x3000).toChar()) else append(fragments.random(random))
        }
    }

    @Test
    fun `LrcParser never throws and keeps its promises on random input`() {
        val random = Random(20261122)
        repeat(20_000) {
            val text = randomText(random)
            val parsed = LrcParser.parse(text)
            assertThat(parsed.lines.all { it.startMs >= 0 }).isTrue()
            if (parsed.synced) {
                assertThat(parsed.lines).isNotEmpty()
                assertThat(parsed.lines.zipWithNext().all { (a, b) -> a.startMs <= b.startMs }).isTrue()
            } else {
                assertThat(parsed.lines.all { it.startMs == 0L }).isTrue()
            }
            // activeIndex stays in range for any position.
            for (position in longArrayOf(Long.MIN_VALUE / 2, -1, 0, 1, 60_000, Long.MAX_VALUE / 2)) {
                val index = LrcParser.activeIndex(parsed.lines, position, 0, parsed.synced)
                assertThat(index).isAtLeast(-1)
                assertThat(index).isLessThan(maxOf(parsed.lines.size, 1))
            }
        }
    }

    @Test
    fun `LrcParser output does not depend on line order for timestamped lines`() {
        val random = Random(99)
        repeat(500) {
            val lines = List(random.nextInt(1, 12)) { i ->
                "[%02d:%02d.%02d]line %d".format(random.nextInt(0, 9), random.nextInt(0, 60), random.nextInt(0, 100), i)
            }
            val a = LrcParser.parse(lines.joinToString("\n")).lines.map { it.startMs }
            val b = LrcParser.parse(lines.shuffled(random).joinToString("\r\n")).lines.map { it.startMs }
            assertThat(b).isEqualTo(a)
        }
    }

    @Test
    fun `M3u8Format parse never throws and yields only usable entries`() {
        val random = Random(4242)
        repeat(20_000) {
            val entries = M3u8Format.parse(randomText(random))
            for (entry in entries) {
                assertThat(entry.relPath).isNotEmpty()
                assertThat(entry.relPath.startsWith("#")).isFalse()
                assertThat(entry.relPath).isEqualTo(entry.relPath.trim())
                val candidates = M3u8Format.importPathCandidates(entry.relPath)
                assertThat(candidates.size).isAtMost(2)
                assertThat(candidates.none { '\\' in it }).isTrue()
            }
        }
    }

    @Test
    fun `M3u8Format write then parse is stable`() {
        val random = Random(77)
        repeat(5_000) {
            val entries = List(random.nextInt(0, 8)) {
                M3u8Entry(
                    relPath = randomText(random),
                    durationSeconds = if (random.nextBoolean()) random.nextInt(-1, 9000) else null,
                    displayTitle = if (random.nextBoolean()) randomText(random) else null,
                )
            }
            val once = M3u8Format.parse(M3u8Format.write(entries))
            val twice = M3u8Format.parse(M3u8Format.write(once))
            assertThat(twice).isEqualTo(once)
            assertThat(once.size).isAtMost(entries.size)
        }
    }

    @Test
    fun `percentDecode never throws and inverts a UTF-8 percent encoding`() {
        val random = Random(5)
        repeat(20_000) {
            val text = randomText(random)
            M3u8Format.percentDecode(text)
            if (text.none { it.isSurrogate() }) {
                val encoded = text.toByteArray(Charsets.UTF_8).joinToString("") { "%%%02X".format(it.toInt() and 0xFF) }
                if (encoded.isNotEmpty()) assertThat(M3u8Format.percentDecode(encoded)).isEqualTo(text)
            }
        }
    }
}
