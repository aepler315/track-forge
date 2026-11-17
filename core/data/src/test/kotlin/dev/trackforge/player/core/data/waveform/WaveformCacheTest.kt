package dev.trackforge.player.core.data.waveform

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.WaveformPeaks
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import androidx.test.core.app.ApplicationProvider
import android.content.Context

@RunWith(RobolectricTestRunner::class)
class WaveformCacheTest {

    @Test
    fun `put get round-trips peaks and evicts oldest when over cap`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = WaveformCache(context)
        val a = WaveformPeaks.fromMonoEnvelopes(1_000, floatArrayOf(-1f), floatArrayOf(1f))
        val b = WaveformPeaks.fromMonoEnvelopes(2_000, floatArrayOf(-0.5f, 0f), floatArrayOf(0.5f, 1f))
        cache.put(1, 10, a, maxBytes = 1024 * 1024)
        cache.put(2, 20, b, maxBytes = 1024 * 1024)
        assertThat(cache.get(1, 10)).isEqualTo(a)
        assertThat(cache.get(2, 20)).isEqualTo(b)

        val tiny = a.encode().size.toLong()
        cache.put(3, 30, a, maxBytes = tiny)
        assertThat(cache.get(3, 30)).isEqualTo(a)
        // Cap of one file: older entries may be gone.
        val remaining = listOfNotNull(cache.get(1, 10), cache.get(2, 20), cache.get(3, 30))
        assertThat(remaining).isNotEmpty()
        assertThat(cache.get(3, 30)).isNotNull()

        cache.clear()
        assertThat(cache.get(3, 30)).isNull()
    }

    @Test
    fun `constructing the cache does not touch the cache directory`() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        var cacheDirReads = 0
        val counting = object : android.content.ContextWrapper(base) {
            override fun getCacheDir(): java.io.File {
                cacheDirReads++
                return super.getCacheDir()
            }
        }
        val cache = WaveformCache(counting)
        // §21.1 [R21.1-10] / BN-210: Hilt builds this on the main thread at cold start.
        assertThat(cacheDirReads).isEqualTo(0)
        runBlocking { cache.sizeBytes() }
        assertThat(cacheDirReads).isEqualTo(1)
    }
}
