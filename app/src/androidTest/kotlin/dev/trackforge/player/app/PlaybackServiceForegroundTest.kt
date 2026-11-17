package dev.trackforge.player.app

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import dev.trackforge.player.app.playback.PlaybackService
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * BN-104 regression (D1 emulator run, 2026-11-17): in-process playback starts [PlaybackService]
 * with startForegroundService and no MediaController ever binds. Media3 must still promote the
 * service to the foreground with its media notification; before the fix it never did and the
 * system killed the app ~30 s after the first play (ForegroundServiceDidNotStartInTimeException).
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class PlaybackServiceForegroundTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val graph = EntryPointAccessors.fromApplication(context, PlaybackTestEntryPoint::class.java)
    private var wav: File? = null

    @After
    fun tearDown(): Unit = runBlocking {
        graph.playbackController().stop()
        clearLibrary()
        wav?.delete()
    }

    @Test
    fun inProcessPlaybackPromotesTheServiceToForegroundWithANotification() {
        // Foreground UI, as on the user's tap (a background start would be a different rule).
        ActivityScenario.launch(MainActivity::class.java).use {
            val songId = runBlocking { seedOneSong() }
            graph.playbackController().playSongIds(listOf(songId))
            assertForegroundWithNotification()
        }
    }

    private fun assertForegroundWithNotification() {

        // The system's own deadline is 10 s (API 31+); the service must get there well inside it.
        val deadline = SystemClock.elapsedRealtime() + 8_000
        var foreground = false
        while (!foreground && SystemClock.elapsedRealtime() < deadline) {
            foreground = serviceIsForeground()
            if (!foreground) SystemClock.sleep(200)
        }
        assertWithMessage("PlaybackService running in the foreground").that(foreground).isTrue()
        val notifications = context.getSystemService(NotificationManager::class.java).activeNotifications
        assertWithMessage("media notification posted").that(notifications.size).isGreaterThan(0)
    }

    @Suppress("DEPRECATION") // getRunningServices still reports the caller's own services.
    private fun serviceIsForeground(): Boolean =
        context.getSystemService(ActivityManager::class.java)
            .getRunningServices(Int.MAX_VALUE)
            .any { it.service.className == PlaybackService::class.java.name && it.foreground }

    private suspend fun seedOneSong(): Long {
        clearLibrary()
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val file = writeWav(File(dir, "fgs-regression.wav")).also { wav = it }
        val rootId = graph.rootDao().upsert(
            Root(
                type = RootType.MAIN,
                treeUri = "content://com.android.externalstorage.documents/tree/primary%3AMusic",
                watch = false,
            ),
        )
        val folderId = graph.folderDao().upsert(Folder(rootId = rootId, relPath = ""))
        return graph.songDao().upsert(
            Song(
                folderId = folderId,
                normKey = "fgs regression",
                fileName = file.name,
                docUri = Uri.fromFile(file).toString(),
                title = "FGS Regression",
                artist = "D1",
                albumArtist = "D1",
                album = "D1",
                durationMs = DURATION_MS,
                codec = "WAV",
                sampleRate = SAMPLE_RATE,
                bitDepth = 16,
                channels = 1,
                addedAt = System.currentTimeMillis(),
                fileSize = file.length(),
                fileMtime = file.lastModified(),
            ),
        )
    }

    private suspend fun clearLibrary() {
        val songs = graph.songDao().getAllActive()
        songs.forEach { graph.variantDao().deleteBySong(it.id) }
        if (songs.isNotEmpty()) graph.songDao().deleteByIds(songs.map { it.id })
        graph.rootDao().getAll().forEach { root ->
            graph.folderDao().deleteByRoot(root.id)
            graph.rootDao().deleteById(root.id)
        }
    }

    /** Mono 16-bit PCM WAV of a quiet 440 Hz sine. */
    private fun writeWav(file: File): File {
        val frames = (SAMPLE_RATE * DURATION_MS / 1000).toInt()
        val dataSize = frames * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()); buf.putInt(36 + dataSize); buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()); buf.putInt(16); buf.putShort(1); buf.putShort(1)
        buf.putInt(SAMPLE_RATE); buf.putInt(SAMPLE_RATE * 2); buf.putShort(2); buf.putShort(16)
        buf.put("data".toByteArray()); buf.putInt(dataSize)
        repeat(frames) { i ->
            buf.putShort((Math.sin(2 * Math.PI * 440.0 * i / SAMPLE_RATE) * 0.1 * Short.MAX_VALUE).toInt().toShort())
        }
        file.parentFile?.mkdirs()
        file.writeBytes(buf.array())
        return file
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
        const val DURATION_MS = 20_000L
    }
}
