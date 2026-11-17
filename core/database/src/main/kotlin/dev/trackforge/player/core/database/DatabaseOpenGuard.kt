package dev.trackforge.player.core.database

import java.io.File
import java.io.IOException

/**
 * Thrown instead of letting Room fail with "A migration from N to M was required but not found"
 * when the on-disk library was written by a newer TrackForge build (plan v1.1 §4.1 [R4.1-04]).
 * The database file is left untouched; there is no destructive downgrade fallback.
 */
class DatabaseDowngradeException(
    val onDiskVersion: Int,
    val supportedVersion: Int,
) : IllegalStateException(
    "The TrackForge library database is schema v$onDiskVersion, written by a newer TrackForge build; " +
        "this build supports up to v$supportedVersion. It was not opened, so your library is unchanged. " +
        "Install the newer TrackForge version to keep using it.",
)

/**
 * Pre-open checks for the Room database, run before Room touches the file (plan v1.1 §4.1).
 *
 * - [R4.1-04] A database newer than [targetVersion] is refused with [DatabaseDowngradeException].
 * - [R4.1-05] Before any migration (on-disk version below [targetVersion]) the database and its
 *   `-wal`/`-shm` siblings are copied into [backupDir] as one timestamped set; only the newest
 *   [keepBackups] sets are kept (BN-046).
 *
 * A missing file (fresh install) or an equal version is a no-op. The version is read from the file
 * bytes, WAL included ([SqliteUserVersion]); the guard never opens the database through SQLite.
 */
class DatabaseOpenGuard(
    private val targetVersion: Int,
    private val backupDir: File,
    private val keepBackups: Int = DEFAULT_KEEP_BACKUPS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val readVersion: (File) -> Int? = ::readUserVersion,
) {
    init {
        require(keepBackups >= 1) { "keepBackups must be at least 1" }
    }

    /** Result of [check], mostly for tests and logging. */
    sealed interface Outcome {
        data object NoDatabase : Outcome
        data object Current : Outcome
        data class BackedUp(val fromVersion: Int, val backup: File) : Outcome
    }

    /** Throws [DatabaseDowngradeException] on a newer database; may throw [IOException] if the backup fails. */
    fun check(databaseFile: File): Outcome {
        if (!databaseFile.isFile) return Outcome.NoDatabase
        // Not an SQLite header: Room's open helper may treat the file as corrupt and delete it,
        // so keep a copy first and let Room report the real failure.
        val onDisk = readVersion(databaseFile)
            ?: return Outcome.BackedUp(UNKNOWN_VERSION, backup(databaseFile, UNKNOWN_VERSION))
        return when {
            onDisk > targetVersion -> throw DatabaseDowngradeException(onDisk, targetVersion)
            onDisk == targetVersion -> Outcome.Current
            // user_version 0 = an empty file SQLite never initialised; Room creates it, nothing to keep.
            onDisk <= 0 -> Outcome.Current
            else -> Outcome.BackedUp(onDisk, backup(databaseFile, onDisk))
        }
    }

    private fun backup(databaseFile: File, fromVersion: Int): File {
        val stamp = clock()
        val from = if (fromVersion == UNKNOWN_VERSION) "unknown" else fromVersion.toString()
        val set = File(backupDir, "$SET_PREFIX$stamp-v$from-to-v$targetVersion")
        val staging = File(backupDir, "${set.name}$STAGING_SUFFIX")
        // A copy interrupted by process death leaves a full-size staging dir; never keep those.
        backupDir.listFiles().orEmpty()
            .filter { it.name.startsWith(SET_PREFIX) && it.name.endsWith(STAGING_SUFFIX) }
            .forEach { it.deleteRecursively() }
        if (!staging.mkdirs()) throw IOException("Cannot create database backup directory $staging")
        try {
            for (suffix in SIBLING_SUFFIXES) {
                val source = File(databaseFile.path + suffix)
                if (source.isFile) source.copyTo(File(staging, databaseFile.name + suffix), overwrite = true)
            }
            set.deleteRecursively()
            if (!staging.renameTo(set)) throw IOException("Cannot finalise database backup $set")
        } catch (e: IOException) {
            staging.deleteRecursively()
            throw e
        }
        prune()
        return set
    }

    /** Keeps the newest [keepBackups] complete sets (ordered by their embedded timestamp). */
    private fun prune() {
        val sets = backupDir.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith(SET_PREFIX) && !it.name.endsWith(STAGING_SUFFIX) }
            .mapNotNull { dir -> setTimestamp(dir.name)?.let { it to dir } }
            .sortedByDescending { it.first }
        sets.drop(keepBackups).forEach { (_, dir) -> dir.deleteRecursively() }
    }

    companion object {
        const val DEFAULT_KEEP_BACKUPS = 2
        const val BACKUP_DIR_NAME = "db-backups"
        /** [Outcome.BackedUp.fromVersion] when the on-disk version could not be read. */
        const val UNKNOWN_VERSION = -1
        private const val SET_PREFIX = "trackforge-"
        private const val STAGING_SUFFIX = ".tmp"
        private val SIBLING_SUFFIXES = listOf("", "-wal", "-shm")

        private fun setTimestamp(name: String): Long? =
            name.removePrefix(SET_PREFIX).substringBefore('-').toLongOrNull()

        /** `PRAGMA user_version` of [file] read from its bytes, or null if it is not an SQLite file. */
        fun readUserVersion(file: File): Int? = SqliteUserVersion.read(file)
    }
}
