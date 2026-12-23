package dev.trackforge.player.core.data.plex

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * Random access to one remote file in [BLOCK]-byte blocks. Reading forwards fetches [AHEAD] blocks
 * in advance (playback); a jump fetches only the block it lands in (tag reads, which touch the
 * head and the tail of a file). Blocking, for one reading thread.
 */
internal class PlexRangeReader(
    val size: Long,
    private val fetch: suspend (offset: Long, length: Int) -> ByteArray,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val blocks = object : LinkedHashMap<Long, Deferred<ByteArray>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Long, Deferred<ByteArray>>): Boolean {
            if (size <= MAX_BLOCKS) return false
            eldest.value.cancel()
            return true
        }
    }
    private var last = NONE

    /** Bytes copied into [dest]; fewer than [length] only at the end of the file. */
    @Throws(IOException::class)
    fun read(offset: Long, length: Int, dest: ByteArray): Int {
        if (offset < 0 || offset >= size) return 0
        val wanted = minOf(length.toLong(), size - offset).toInt()
        var copied = 0
        while (copied < wanted) {
            val at = offset + copied
            val index = at / BLOCK
            val block = block(index)
            val from = (at - index * BLOCK).toInt()
            val n = minOf(wanted - copied, block.size - from)
            block.copyInto(dest, copied, from, from + n)
            copied += n
        }
        return copied
    }

    fun close() = scope.cancel()

    private fun block(index: Long): ByteArray {
        val request = request(index)
        if (index == last + 1 && last != NONE) {
            for (next in index + 1..minOf(index + AHEAD, (size - 1) / BLOCK)) request(next)
        }
        last = index
        return try {
            runBlocking { request.await() }
        } catch (e: Exception) {
            blocks.remove(index)
            throw e as? IOException ?: IOException("Read cancelled", e)
        }
    }

    private fun request(index: Long): Deferred<ByteArray> {
        // A read-ahead that failed is asked again when its block is really needed.
        blocks[index]?.takeUnless { it.isCancelled }?.let { return it }
        val start = index * BLOCK
        val length = minOf(BLOCK, size - start).toInt()
        return scope.async { fetch(start, length) }.also { blocks[index] = it }
    }

    companion object {
        const val BLOCK = 128L * 1024
        const val AHEAD = 6
        private const val MAX_BLOCKS = 16
        private const val NONE = -2L
    }
}
