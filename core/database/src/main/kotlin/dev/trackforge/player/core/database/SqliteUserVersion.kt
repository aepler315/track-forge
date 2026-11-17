package dev.trackforge.player.core.database

import java.io.File
import java.io.RandomAccessFile

/**
 * Reads a database's `PRAGMA user_version` straight from the file bytes, without opening it
 * through SQLite (plan v1.1 §4.1, used by [DatabaseOpenGuard]).
 *
 * Opening through SQLite is not side-effect free: the framework's default error handler deletes a
 * file it judges corrupt, closing the last connection checkpoints/removes the WAL, and a read-only
 * open of a WAL-mode file whose `-shm` is absent fails with SQLITE_CANTOPEN. Reading bytes avoids
 * all three, so the guard can look before anything is copied.
 *
 * user_version lives at offset 60 of page 1. In WAL mode the newest committed copy of page 1 may
 * still be in `<db>-wal` (e.g. after a migration that was never checkpointed), so the WAL is
 * scanned with the same validity rules SQLite uses for recovery (matching salts, cumulative
 * checksums, only frames up to the last commit frame count).
 */
internal object SqliteUserVersion {

    private val MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    private const val USER_VERSION_OFFSET = 60
    private const val WAL_HEADER_SIZE = 32
    private const val WAL_FRAME_HEADER_SIZE = 24
    private const val WAL_MAGIC_LE = 0x377f0682
    private const val WAL_MAGIC_BE = 0x377f0683

    /** The user_version, 0 for an empty file, or null when the file is not an SQLite database. */
    fun read(databaseFile: File): Int? {
        val length = databaseFile.length()
        if (length == 0L) return 0
        if (length < 100) return null
        val header = ByteArray(100)
        RandomAccessFile(databaseFile, "r").use { it.readFully(header) }
        if (!header.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
        val mainVersion = header.int(USER_VERSION_OFFSET, bigEndian = true)
        // Header bytes 18/19 are the read/write format versions; 2 = WAL. Otherwise SQLite ignores any -wal.
        val walMode = header[18].toInt() == 2 || header[19].toInt() == 2
        if (!walMode) return mainVersion
        return newestCommittedPage1(File(databaseFile.path + "-wal"))
            ?.int(USER_VERSION_OFFSET, bigEndian = true)
            ?: mainVersion
    }

    /** Page 1 as of the last valid commit in [wal], or null if the WAL holds no committed page 1. */
    private fun newestCommittedPage1(wal: File): ByteArray? {
        if (!wal.isFile || wal.length() < WAL_HEADER_SIZE) return null
        RandomAccessFile(wal, "r").use { raf ->
            val header = ByteArray(WAL_HEADER_SIZE).also { raf.readFully(it) }
            val magic = header.int(0, bigEndian = true)
            if (magic != WAL_MAGIC_LE && magic != WAL_MAGIC_BE) return null
            val nativeBe = magic == WAL_MAGIC_BE
            val pageSize = header.int(8, bigEndian = true).let { if (it == 1) 65536 else it }
            if (pageSize < 512 || pageSize > 65536 || pageSize and (pageSize - 1) != 0) return null
            val salt1 = header.int(16, bigEndian = true)
            val salt2 = header.int(20, bigEndian = true)
            val sum = checksum(header, 0, 24, nativeBe, 0, 0)
            if (sum.first != header.int(24, bigEndian = true) || sum.second != header.int(28, bigEndian = true)) return null

            var s0 = sum.first
            var s1 = sum.second
            var pending: ByteArray? = null
            var committed: ByteArray? = null
            val frame = ByteArray(WAL_FRAME_HEADER_SIZE + pageSize)
            while (raf.length() - raf.filePointer >= frame.size) {
                raf.readFully(frame)
                if (frame.int(8, true) != salt1 || frame.int(12, true) != salt2) break
                val afterHeader = checksum(frame, 0, 8, nativeBe, s0, s1)
                val afterPage = checksum(frame, WAL_FRAME_HEADER_SIZE, pageSize, nativeBe, afterHeader.first, afterHeader.second)
                if (afterPage.first != frame.int(16, true) || afterPage.second != frame.int(20, true)) break
                s0 = afterPage.first
                s1 = afterPage.second
                if (frame.int(0, true) == 1) pending = frame.copyOfRange(WAL_FRAME_HEADER_SIZE, frame.size)
                if (frame.int(4, true) != 0) { // commit frame: everything so far is durable
                    if (pending != null) committed = pending
                    pending = null
                }
            }
            return committed
        }
    }

    /** SQLite's WAL checksum over [len] bytes (a multiple of 8) of [data] starting at [off]. */
    private fun checksum(data: ByteArray, off: Int, len: Int, bigEndian: Boolean, init0: Int, init1: Int): Pair<Int, Int> {
        var s0 = init0
        var s1 = init1
        var i = off
        while (i < off + len) {
            s0 += data.int(i, bigEndian) + s1
            s1 += data.int(i + 4, bigEndian) + s0
            i += 8
        }
        return s0 to s1
    }

    private fun ByteArray.int(at: Int, bigEndian: Boolean): Int {
        val b0 = this[at].toInt() and 0xff
        val b1 = this[at + 1].toInt() and 0xff
        val b2 = this[at + 2].toInt() and 0xff
        val b3 = this[at + 3].toInt() and 0xff
        return if (bigEndian) (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        else (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
    }
}
