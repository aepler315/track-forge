package dev.trackforge.player.core.data.waveform

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.common.WaveformPeaks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** On-disk LRU of waveform peak files, keyed by songId+mtime (§11). */
@Singleton
class WaveformCache @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    // Context.getCacheDir() stats/creates the directory. Resolved on first use (always inside an
    // IO block) so constructing the singleton on the main thread does no disk I/O (R21.1-10, BN-210).
    private val dir by lazy { File(context.cacheDir, "waveforms") }
    private val mutex = Mutex()

    suspend fun get(songId: Long, mtime: Long): WaveformPeaks? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = fileFor(songId, mtime)
            if (!file.isFile) return@withLock null
            file.setLastModified(System.currentTimeMillis())
            WaveformPeaks.decode(file.readBytes())
        }
    }

    suspend fun put(songId: Long, mtime: Long, peaks: WaveformPeaks, maxBytes: Long) = withContext(Dispatchers.IO) {
        mutex.withLock {
            dir.mkdirs()
            val written = fileFor(songId, mtime)
            written.writeBytes(peaks.encode())
            evictUnlocked(maxBytes, keep = written)
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    suspend fun sizeBytes(): Long = withContext(Dispatchers.IO) {
        mutex.withLock { dir.listFiles()?.sumOf { it.length() } ?: 0L }
    }

    internal fun fileFor(songId: Long, mtime: Long): File = File(dir, "${songId}_$mtime.wf")

    /**
     * Oldest first. [keep] (the entry just written) is never evicted: files written within one
     * timestamp tick share a lastModified, and on a coarse filesystem clock the new entry could
     * otherwise sort first and be deleted by its own put (BN-435).
     */
    private fun evictUnlocked(maxBytes: Long, keep: File) {
        if (maxBytes <= 0L) return
        val all = dir.listFiles() ?: return
        var total = all.sumOf { it.length() }
        val files = all.filter { it != keep }.sortedWith(compareBy({ it.lastModified() }, { it.name }))
        for (file in files) {
            if (total <= maxBytes) break
            total -= file.length()
            file.delete()
        }
    }
}
