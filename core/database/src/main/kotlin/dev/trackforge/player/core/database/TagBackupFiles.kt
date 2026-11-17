package dev.trackforge.player.core.database

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * §4 / §15 tag-backup blob store (v13): `<baseDir>/tag-backups/<uuid>.bin`, where [baseDir] is
 * `noBackupFilesDir` in production (excluded from Auto Backup). `tag_backups.blobPath` stores the
 * path relative to [baseDir], so the rows survive a data-dir move.
 *
 * Until the native TagLib writer lands (M2-D1) the blob is the `TagFields` encoding the editor has
 * always stored; the row and file layout are already the final §4 shape.
 */
class TagBackupFiles(private val baseDir: File) {

    data class Written(val blobPath: String, val sha256: String, val sizeBytes: Long)

    /**
     * Writes [bytes] to a new file and makes it durable (fsync, then an atomic rename) before
     * returning, so a row inserted afterwards never points at a partial file.
     */
    fun write(bytes: ByteArray): Written {
        val dir = File(baseDir, DIR_NAME)
        check(dir.isDirectory || dir.mkdirs()) { "Cannot create $dir" }
        val name = "${UUID.randomUUID()}.bin"
        val tmp = File(dir, "$name.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        val target = File(dir, name)
        check(tmp.renameTo(target)) { "Cannot move $tmp to $target" }
        return Written(blobPath = "$DIR_NAME/$name", sha256 = sha256Hex(bytes), sizeBytes = bytes.size.toLong())
    }

    /** The blob at [blobPath], or null when the file is gone or unreadable. */
    fun read(blobPath: String): ByteArray? {
        val file = resolve(blobPath) ?: return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    fun delete(blobPath: String): Boolean = resolve(blobPath)?.delete() ?: false

    /** Confines [blobPath] to the store directory (rows are data, never trusted as paths). */
    private fun resolve(blobPath: String): File? {
        val dir = File(baseDir, DIR_NAME).canonicalFile
        val file = File(baseDir, blobPath).canonicalFile
        return file.takeIf { it.parentFile == dir && it.isFile }
    }

    companion object {
        const val DIR_NAME = "tag-backups"

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
