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
    @ApplicationContext context: Context,
) {
    private val dir = File(context.cacheDir, "waveforms")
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
            fileFor(songId, mtime).writeBytes(peaks.encode())
            evictUnlocked(maxBytes)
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

    private fun evictUnlocked(maxBytes: Long) {
        if (maxBytes <= 0L) return
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= maxBytes) break
            total -= file.length()
            file.delete()
        }
    }
}
