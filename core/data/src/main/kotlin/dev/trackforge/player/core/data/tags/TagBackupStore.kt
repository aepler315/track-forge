package dev.trackforge.player.core.data.tags

import android.content.Context
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.database.Migration12To13.LEGACY_TAG_BACKUPS
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.TagBackup
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * §4 `tag_backups` / §15: a song's original tags, written once to
 * `noBackupFilesDir/tag-backups/<uuid>.bin` with a metadata row. The file is complete on disk
 * before its row exists, so a row always has a payload; a crash in between leaves an unused file.
 */
@Singleton
class TagBackupStore internal constructor(
    private val db: AppDatabase,
    /** Deferred: `noBackupFilesDir` creates the directory, which must not happen on the main thread. */
    private val baseDir: () -> File,
) {
    @Inject
    constructor(db: AppDatabase, @ApplicationContext context: Context) : this(db, { context.noBackupFilesDir })

    private val dao = db.tagBackupDao()
    private val lock = Mutex()

    @Volatile
    private var relocated = false

    suspend fun has(songId: Long): Boolean = withContext(Dispatchers.IO) {
        lock.withLock { dao.getForSong(songId) != null || readLegacy(songId) != null }
    }

    /** Stores [payload] as [song]'s original tags unless it already has a backup. */
    suspend fun backUpOnce(song: Song, payload: ByteArray): Unit = withContext(Dispatchers.IO) {
        relocateLegacy()
        lock.withLock {
            if (dao.getForSong(song.id) == null) dao.insert(store(song.id, song, payload, System.currentTimeMillis()))
        }
    }

    /** The original tags, or null when there is no backup or its file is missing or damaged. */
    suspend fun read(songId: Long): ByteArray? = withContext(Dispatchers.IO) {
        lock.withLock {
            val row = dao.getForSong(songId) ?: return@withLock readLegacy(songId)?.first
            val payload = try {
                File(baseDir(), row.blobPath).readBytes()
            } catch (e: IOException) {
                Timber.e(e, "Tag backup %d is unreadable", row.id)
                return@withLock null
            }
            payload.takeIf { sha256(it) == row.sha256 }
                ?: null.also { Timber.e("Tag backup %d does not match its checksum", row.id) }
        }
    }

    /**
     * Moves the backups that schema 12 kept as BLOBs into files, then drops the old table. Each
     * one leaves the table in the transaction that adds its new row, so an interrupted run
     * resumes. Throws when a file cannot be written; what is left stays readable through [read].
     */
    suspend fun relocateLegacy(): Unit = withContext(Dispatchers.IO) {
        if (relocated) return@withContext
        lock.withLock {
            if (relocated) return@withLock
            if (legacyExists()) {
                val songIds = sql().query("SELECT songId FROM $LEGACY_TAG_BACKUPS").use { c ->
                    buildList { while (c.moveToNext()) add(c.getLong(0)) }
                }
                for (songId in songIds) {
                    val (payload, createdAt) = readLegacy(songId) ?: continue
                    val row = store(songId, db.songDao().getById(songId), payload, createdAt)
                    db.withTransaction {
                        dao.insert(row)
                        sql().execSQL("DELETE FROM $LEGACY_TAG_BACKUPS WHERE songId = ?", arrayOf<Any>(songId))
                    }
                }
                sql().execSQL("DROP TABLE $LEGACY_TAG_BACKUPS")
                Timber.i("Moved %d tag backups to files", songIds.size)
            }
            relocated = true
        }
    }

    /** Writes [payload] to its file, synced and renamed into place, and returns the row to insert. */
    private fun store(songId: Long, song: Song?, payload: ByteArray, createdAt: Long): TagBackup {
        val path = "$DIR/${UUID.randomUUID()}.bin"
        val target = File(baseDir(), path)
        val dir = checkNotNull(target.parentFile)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create $dir")
        val temp = File(dir, target.name + ".tmp")
        try {
            FileOutputStream(temp).use {
                it.write(payload)
                it.fd.sync()
            }
            if (!temp.renameTo(target)) throw IOException("Cannot move a tag backup into place")
        } finally {
            temp.delete()
        }
        return TagBackup(
            rootId = song?.rootId,
            relPath = song?.relPath,
            fileSize = song?.fileSize ?: 0,
            fileMtime = song?.fileMtime ?: 0,
            songId = songId,
            blobPath = path,
            sha256 = sha256(payload),
            sizeBytes = payload.size.toLong(),
            createdAt = createdAt,
        )
    }

    private fun sql() = db.openHelper.writableDatabase

    private fun legacyExists(): Boolean =
        sql().query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = '$LEGACY_TAG_BACKUPS'")
            .use { it.moveToFirst() }

    private fun readLegacy(songId: Long): Pair<ByteArray, Long>? {
        if (relocated || !legacyExists()) return null
        return sql().query(
            "SELECT originalTagBlob, createdAt FROM $LEGACY_TAG_BACKUPS WHERE songId = ?",
            arrayOf<Any>(songId),
        ).use { if (it.moveToFirst()) it.getBlob(0) to it.getLong(1) else null }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val DIR = "tag-backups"
    }
}
