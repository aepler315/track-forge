package dev.trackforge.player.core.data.plex

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/** BN-460: block cache and read-ahead behind the proxy file descriptor. */
class PlexRangeReaderTest {
    private val block = PlexRangeReader.BLOCK.toInt()
    private val file = ByteArray(block * 20 + 777) { (it * 31 + it / 251).toByte() }
    private val fetched = Collections.synchronizedList(mutableListOf<Long>())
    private val reader = PlexRangeReader(file.size.toLong()) { offset, length ->
        fetched += offset / block
        file.copyOfRange(offset.toInt(), offset.toInt() + length)
    }

    @Test
    fun `sequential reads return the file and fetch each block once`() {
        val out = ByteArray(file.size)
        var at = 0
        while (at < out.size) {
            val chunk = ByteArray(100_000)
            val n = reader.read(at.toLong(), chunk.size, chunk)
            chunk.copyInto(out, at, 0, n)
            at += n
        }
        assertThat(out.contentEquals(file)).isTrue()
        assertThat(reader.read(file.size.toLong(), 10, ByteArray(10))).isEqualTo(0)
        assertThat(fetched.sorted()).isEqualTo((0L..20L).toList())
        reader.close()
    }

    @Test
    fun `head and tail reads fetch only their blocks`() {
        val buf = ByteArray(64)
        reader.read(0, 64, buf)
        val n = reader.read(file.size - 30L, 64, buf)
        assertThat(n).isEqualTo(30)
        assertThat(buf.copyOf(30)).isEqualTo(file.copyOfRange(file.size - 30, file.size))
        assertThat(fetched).containsExactly(0L, 20L)
        reader.close()
    }

    @Test
    fun `a failed block is an IOException and is asked again on the next read`() {
        val down = AtomicBoolean(true)
        val flaky = PlexRangeReader(1_000) { _, length -> if (down.get()) throw IOException("gone") else ByteArray(length) { 7 } }
        assertThrows<IOException> { flaky.read(0, 10, ByteArray(10)) }
        down.set(false)
        val buf = ByteArray(10)
        assertThat(flaky.read(0, 10, buf)).isEqualTo(10)
        assertThat(buf[9]).isEqualTo(7)
        flaky.close()
    }
}
