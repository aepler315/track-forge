package dev.trackforge.player.core.data.plex

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Opens [PlexUris] documents as seekable, read-only file descriptors (BN-460): the kernel's reads
 * become range requests to the Plex server. The decode lanes and TagLib need a real fd ([R5-03]),
 * so with this neither knows that the file is remote. Not exported, no grants.
 */
class PlexFileProvider : ContentProvider() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun plexLibrary(): PlexLibrary
    }

    private val library: PlexLibrary by lazy {
        EntryPointAccessors.fromApplication(appContext(), Dependencies::class.java).plexLibrary()
    }

    /** `requireContext()` needs API 30. */
    private fun appContext() = checkNotNull(context) { "provider not attached" }

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Plex files are read-only")
        val docUri = uri.toString()
        val part = findPart(docUri) ?: throw FileNotFoundException("Not in the last listing of the Plex library")
        val storage = appContext().getSystemService(StorageManager::class.java)
        // One thread per open file: a stalled stem must not hold up the others.
        val thread = HandlerThread("plex-read").apply { start() }
        val reader = PlexRangeReader(part.size) { offset, length -> library.range(docUri, part, offset, length) }
        try {
            return storage.openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY,
                Callback(reader, thread) { library.readFailures.incrementAndGet() },
                Handler(thread.looper),
            )
        } catch (e: IOException) {
            reader.close()
            thread.quitSafely()
            throw FileNotFoundException("Cannot open the Plex file").apply { initCause(e) }
        }
    }

    private class Callback(
        private val reader: PlexRangeReader,
        private val thread: HandlerThread,
        private val onFailure: () -> Unit,
    ) : ProxyFileDescriptorCallback() {
        override fun onGetSize(): Long = reader.size

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
            reader.read(offset, size, data)
        } catch (e: IOException) {
            Timber.w("Plex read failed: %s", e.message)
            onFailure()
            throw ErrnoException("read", OsConstants.EIO)
        }

        override fun onRelease() {
            reader.close()
            thread.quitSafely()
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(columns)
        val part = findPart(uri.toString()) ?: return cursor
        cursor.addRow(
            columns.map {
                when (it) {
                    OpenableColumns.DISPLAY_NAME -> part.path.substringAfterLast('/')
                    OpenableColumns.SIZE -> part.size
                    else -> null
                }
            },
        )
        return cursor
    }

    private fun findPart(docUri: String): PlexPart? = try {
        runBlocking { library.part(docUri) }
    } catch (e: IOException) {
        Timber.w("Plex file lookup failed: %s", e.message)
        null
    }

    override fun getType(uri: Uri): String = "audio/*"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 0

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0
}
