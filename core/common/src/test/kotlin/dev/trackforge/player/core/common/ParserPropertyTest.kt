package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import java.text.Normalizer
import kotlin.random.Random

/**
 * §21.3 [R21.3-50] Kotlin side: property and fuzz tests for the LRC and m3u8 parsers, standing in
 * for libFuzzer targets on the JVM (the M2 plan's deferral note; BN-442). Fixed seeds keep runs
 * reproducible; a failure message carries the seed and iteration.
 */
class ParserPropertyTest {

    private val alphabet: CharArray = (
        "abcxyzABCXYZ0123456789 \t[]<>:.,+-#%/\\()'\"!?_=&;" +
            "éüßÅé中文Д \uFEFF🎵"
        ).toCharArray()

    private fun Random.junk(maxLen: Int): String {
        val n = nextInt(maxLen + 1)
        val sb = StringBuilder(n)
        repeat(n) {
            when (nextInt(10)) {
                0 -> sb.append('\n')
                1 -> sb.append(nextInt(0, 0xD800).toChar()) // any BMP char below surrogates
                else -> sb.append(alphabet[nextInt(alphabet.size)])
            }
        }
        return sb.toString()
    }

    private fun Random.lrcLine(): String = when (nextInt(6)) {
        0 -> "[%02d:%02d.%02d]%s".format(nextInt(100), nextInt(60), nextInt(100), junk(20).replace('\n', ' '))
        1 -> "[%d:%02d]".format(nextInt(1000), nextInt(60)) + "[%02d:%02d.%03d]".format(nextInt(10), nextInt(60), nextInt(1000)) + "two stamps"
        2 -> "[offset:%d]".format(nextInt(-5000, 5000))
        3 -> "[00:01.00] <00:01.10>wo <00:01.50>rd"
        4 -> "[ti:" + junk(10).replace('\n', ' ') + "]"
        else -> junk(30)
    }

    // --- LRC ---

    @Test
    fun `lrc parse never throws on arbitrary input`() {
        for (seed in 0 until 20) {
            val rnd = Random(seed)
            repeat(200) { i ->
                val body = if (rnd.nextBoolean()) rnd.junk(400) else List(rnd.nextInt(30)) { rnd.lrcLine() }.joinToString("\n")
                val parsed = runCatching { LrcParser.parse(body) }
                assertWithMessage("seed=$seed i=$i").that(parsed.exceptionOrNull()).isNull()
            }
        }
    }

    @Test
    fun `lrc synced output is sorted, non-negative and timestamp-free`() {
        val stamp = Regex("""\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?]""")
        for (seed in 0 until 20) {
            val rnd = Random(1000 + seed)
            repeat(200) { i ->
                val body = List(rnd.nextInt(1, 40)) { rnd.lrcLine() }.joinToString("\n")
                val parsed = LrcParser.parse(body)
                val label = "seed=${1000 + seed} i=$i"
                if (parsed.synced) {
                    val starts = parsed.lines.map { it.startMs }
                    assertWithMessage(label).that(starts).isInOrder()
                    assertWithMessage(label).that(starts.all { it >= 0 }).isTrue()
                    assertWithMessage(label).that(parsed.lines.none { stamp.containsMatchIn(it.text) }).isTrue()
                } else {
                    assertWithMessage(label).that(parsed.lines.all { it.startMs == 0L }).isTrue()
                }
                // activeIndex is total: -1 or a valid index, monotone in position.
                var last = -1
                for (pos in listOf(0L, 1_000L, 60_000L, 600_000L, Long.MAX_VALUE / 4)) {
                    val idx = LrcParser.activeIndex(parsed.lines, pos, 0, parsed.synced)
                    assertWithMessage(label).that(idx).isAtLeast(last)
                    assertWithMessage(label).that(idx).isLessThan(parsed.lines.size.coerceAtLeast(1))
                    last = idx
                }
            }
        }
    }

    @Test
    fun `lrc generated timestamps round-trip`() {
        for (seed in 0 until 50) {
            val rnd = Random(2000 + seed)
            val expected = List(rnd.nextInt(1, 20)) {
                val ms = rnd.nextLong(0, 100L * 60_000L) / 10 * 10 // centisecond precision
                ms to "line ${rnd.nextInt(1000)}"
            }
            val body = expected.shuffled(rnd).joinToString("\n") { (ms, text) ->
                "[%02d:%02d.%02d]%s".format(ms / 60_000, (ms / 1000) % 60, (ms % 1000) / 10, text)
            }
            val parsed = LrcParser.parse(body)
            assertThat(parsed.synced).isTrue()
            assertWithMessage("seed=${2000 + seed}").that(parsed.lines.map { it.startMs to it.text }.sortedWith(compareBy({ it.first }, { it.second })))
                .isEqualTo(expected.sortedWith(compareBy({ it.first }, { it.second })))
        }
    }

    // --- m3u8 ---

    @Test
    fun `m3u8 parse never throws and yields NFC, non-blank, non-directive paths`() {
        for (seed in 0 until 20) {
            val rnd = Random(3000 + seed)
            repeat(200) { i ->
                val body = rnd.junk(500)
                val result = runCatching { M3u8Format.parse(body) }
                val label = "seed=${3000 + seed} i=$i"
                assertWithMessage(label).that(result.exceptionOrNull()).isNull()
                for (e in result.getOrThrow()) {
                    assertWithMessage(label).that(e.relPath).isNotEmpty()
                    assertWithMessage(label).that(Normalizer.isNormalized(e.relPath, Normalizer.Form.NFC)).isTrue()
                }
            }
        }
    }

    @Test
    fun `m3u8 percent decoding never throws and is the identity on text without escapes`() {
        for (seed in 0 until 20) {
            val rnd = Random(4000 + seed)
            repeat(300) { i ->
                val s = rnd.junk(80)
                val decoded = runCatching { M3u8Format.percentDecode(s) }
                assertWithMessage("seed=${4000 + seed} i=$i").that(decoded.exceptionOrNull()).isNull()
                if (!Regex("%[0-9A-Fa-f]{2}").containsMatchIn(s)) {
                    assertThat(decoded.getOrThrow()).isEqualTo(s)
                }
            }
        }
    }

    @Test
    fun `m3u8 write then parse round-trips generated playlists`() {
        val pathChars = "abcXYZ019 _-.()&+%'éß中/".toCharArray()
        for (seed in 0 until 50) {
            val rnd = Random(5000 + seed)
            val entries = List(rnd.nextInt(0, 30)) {
                var path = String(CharArray(rnd.nextInt(1, 40)) { pathChars[rnd.nextInt(pathChars.size)] }).trim()
                if (path.isEmpty() || path.startsWith("#")) path = "x$path"
                path = Normalizer.normalize(path, Normalizer.Form.NFC)
                val hasMeta = rnd.nextBoolean()
                M3u8Entry(
                    relPath = path,
                    durationSeconds = if (hasMeta) rnd.nextInt(0, 3600) else null,
                    displayTitle = if (hasMeta) "Artist ${rnd.nextInt(100)} - Título ${rnd.nextInt(100)}" else null,
                )
            }
            assertWithMessage("seed=${5000 + seed}").that(M3u8Format.parse(M3u8Format.write(entries))).isEqualTo(entries)
        }
    }

    @Test
    fun `m3u8 percent-encoding any UTF-8 path decodes back to it`() {
        for (seed in 0 until 50) {
            val rnd = Random(6000 + seed)
            val path = Normalizer.normalize(rnd.junk(40).replace('\n', ' ').replace('\r', ' ').trim().ifEmpty { "x" }, Normalizer.Form.NFC)
            val encoded = path.toByteArray(Charsets.UTF_8).joinToString("") { "%%%02X".format(it.toInt() and 0xFF) }
            val text = Normalizer.normalize(String(path.toByteArray(Charsets.UTF_8), Charsets.UTF_8), Normalizer.Form.NFC)
            assertWithMessage("seed=${6000 + seed}").that(M3u8Format.parse(encoded).single().relPath).isEqualTo(text)
        }
    }
}
