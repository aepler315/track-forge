package dev.trackforge.player.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import javax.inject.Provider

/** Plan v1.1 §4.1 [R4.1-04] downgrade refusal and [R4.1-05] pre-migration backup. */
@RunWith(RobolectricTestRunner::class)
class DatabaseOpenGuardTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val dbName = "guard-test.db"
    private val dbFile get() = context.getDatabasePath(dbName)
    private lateinit var backupDir: File

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Before
    fun setUp() {
        backupDir = File(context.noBackupFilesDir, "guard-test-backups").apply { deleteRecursively() }
    }

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
        context.deleteDatabase(DatabaseModule.DATABASE_NAME)
        backupDir.deleteRecursively()
        File(context.noBackupFilesDir, DatabaseOpenGuard.BACKUP_DIR_NAME).deleteRecursively()
    }

    private fun createDb(version: Int, name: String = dbName): File {
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE marker (v INTEGER)")
            db.execSQL("INSERT INTO marker VALUES ($version)")
            db.version = version
        }
        return file
    }

    @Test
    fun `reading the version of a real older database leaves it intact`() {
        val file = createDb(9)
        val outcome = guard().check(file) as DatabaseOpenGuard.Outcome.BackedUp
        assertThat(outcome.fromVersion).isEqualTo(9)
        assertThat(File(outcome.backup, dbName).readBytes()).isEqualTo(file.readBytes())
        // The copy is a real database at the old version.
        assertThat(DatabaseOpenGuard.readUserVersion(File(outcome.backup, dbName))).isEqualTo(9)
    }

    @Test
    fun `version committed only to the WAL is read from the WAL`() {
        val file = dbFile.apply { parentFile?.mkdirs() }
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            db.rawQuery("PRAGMA journal_mode=WAL", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA wal_autocheckpoint=0", null).use { it.moveToFirst() }
            db.execSQL("CREATE TABLE marker (v INTEGER)")
            db.version = 9
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            db.version = 11 // committed, but only in -wal
            assertThat(File(file.path + "-wal").length()).isGreaterThan(0L)

            val mainHeader = file.readBytes().copyOfRange(60, 64)
            assertThat(java.nio.ByteBuffer.wrap(mainHeader).int).isEqualTo(9)
            assertThat(DatabaseOpenGuard.readUserVersion(file)).isEqualTo(11)
            assertThrows(DatabaseDowngradeException::class.java) { guard().check(file) }
        } finally {
            db.close()
        }
    }

    @Test
    fun `non-sqlite and empty files are recognised`() {
        val file = dbFile.apply { parentFile?.mkdirs() }
        file.writeBytes(ByteArray(0))
        assertThat(DatabaseOpenGuard.readUserVersion(file)).isEqualTo(0)
        file.writeText("x".repeat(200))
        assertThat(DatabaseOpenGuard.readUserVersion(file)).isNull()
    }

    private fun guard(clock: () -> Long = { 1_000L }) =
        DatabaseOpenGuard(targetVersion = 10, backupDir = backupDir, clock = clock)

    private fun backupSets(): List<File> =
        backupDir.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }

    @Test
    fun `missing database is a no-op and creates nothing`() {
        context.deleteDatabase(dbName)
        assertThat(guard().check(dbFile)).isEqualTo(DatabaseOpenGuard.Outcome.NoDatabase)
        assertThat(dbFile.exists()).isFalse()
        assertThat(backupDir.exists()).isFalse()
    }

    @Test
    fun `current version is not backed up`() {
        createDb(10)
        assertThat(guard().check(dbFile)).isEqualTo(DatabaseOpenGuard.Outcome.Current)
        assertThat(backupSets()).isEmpty()
    }

    @Test
    fun `older version is copied with its wal and shm siblings before migrating`() {
        val file = createDb(9)
        File(file.path + "-wal").writeText("wal-bytes")
        File(file.path + "-shm").writeText("shm-bytes")

        // Placeholder siblings are not a valid WAL; stub the read so only the copy is under test.
        val outcome = DatabaseOpenGuard(targetVersion = 10, backupDir = backupDir, clock = { 1_000L }, readVersion = { 9 })
            .check(file) as DatabaseOpenGuard.Outcome.BackedUp

        assertThat(outcome.fromVersion).isEqualTo(9)
        assertThat(outcome.backup.name).isEqualTo("trackforge-1000-v9-to-v10")
        assertThat(File(outcome.backup, dbName).readBytes()).isEqualTo(file.readBytes())
        assertThat(File(outcome.backup, "$dbName-wal").readText()).isEqualTo("wal-bytes")
        assertThat(File(outcome.backup, "$dbName-shm").readText()).isEqualTo("shm-bytes")
    }

    @Test
    fun `only the newest two backup sets are kept`() {
        val file = createDb(3)
        var now = 900L
        val guard = guard { now }
        repeat(3) {
            guard.check(file)
            now += 100L // 900, 1000, 1100: lexical name order would keep 900 and 1100
        }
        assertThat(backupSets().map { it.name })
            .containsExactly("trackforge-1000-v3-to-v10", "trackforge-1100-v3-to-v10")
    }

    @Test
    fun `interrupted staging copies are removed on the next backup`() {
        val stale = File(backupDir, "trackforge-5-v9-to-v10.tmp").apply { mkdirs() }
        File(stale, dbName).writeText("partial")
        guard().check(createDb(9))
        assertThat(stale.exists()).isFalse()
        assertThat(backupSets().map { it.name }).containsExactly("trackforge-1000-v9-to-v10")
    }

    @Test
    fun `newer version is refused with a clear error and left untouched`() {
        val file = createDb(11)
        val before = file.readBytes()

        val error = assertThrows(DatabaseDowngradeException::class.java) { guard().check(file) }

        assertThat(error.onDiskVersion).isEqualTo(11)
        assertThat(error.supportedVersion).isEqualTo(10)
        assertThat(error.message).contains("v11")
        assertThat(error.message).contains("newer TrackForge")
        assertThat(file.readBytes()).isEqualTo(before)
        assertThat(backupSets()).isEmpty()
    }

    @Test
    fun `unreadable database is still backed up before Room sees it`() {
        val file = dbFile.apply { parentFile?.mkdirs(); writeText("not a database at all, just text padding") }
        val outcome = guard().check(file) as DatabaseOpenGuard.Outcome.BackedUp
        assertThat(outcome.fromVersion).isEqualTo(DatabaseOpenGuard.UNKNOWN_VERSION)
        assertThat(File(outcome.backup, dbName).readText()).startsWith("not a database")
    }

    // --- Production open path ----------------------------------------------------------

    private fun provide(): AppDatabase {
        lateinit var db: AppDatabase
        db = DatabaseModule.provideAppDatabase(context, Provider { db })
        return db
    }

    @Test
    fun `production open refuses a database from a newer build`() {
        val file = createDb(AppDatabase.VERSION + 1, DatabaseModule.DATABASE_NAME)
        // BN-210: providing the database never reads the file; the refusal comes at the first open.
        val db = provide()
        try {
            assertThrows(DatabaseDowngradeException::class.java) { db.openHelper.writableDatabase }
            // Still refused on a retry, and the file is untouched.
            assertThrows(DatabaseDowngradeException::class.java) { db.openHelper.readableDatabase }
            assertThat(DatabaseOpenGuard.readUserVersion(file)).isEqualTo(AppDatabase.VERSION + 1)
        } finally {
            db.close()
        }
    }

    @Test
    fun `providing the database does no file work until the first open`() {
        helper.createDatabase(DatabaseModule.DATABASE_NAME, AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION).close()
        val backups = File(context.noBackupFilesDir, DatabaseOpenGuard.BACKUP_DIR_NAME)

        val db = provide()
        try {
            // §21.1 [R21.1-10]: the provider runs on the main thread, so no backup has been taken yet.
            assertThat(backups.listFiles().orEmpty()).isEmpty()
            assertThat(db.openHelper.writableDatabase.version).isEqualTo(AppDatabase.VERSION)
            assertThat(backups.listFiles().orEmpty()).hasLength(1)
        } finally {
            db.close()
        }
    }

    @Test
    fun `production open backs up v9 and then migrates it`() {
        helper.createDatabase(DatabaseModule.DATABASE_NAME, AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION).close()

        val db = provide()
        try {
            assertThat(db.openHelper.writableDatabase.version).isEqualTo(AppDatabase.VERSION)
        } finally {
            db.close()
        }

        val sets = File(context.noBackupFilesDir, DatabaseOpenGuard.BACKUP_DIR_NAME).listFiles().orEmpty()
        assertThat(sets).hasLength(1)
        val copy = File(sets.single(), DatabaseModule.DATABASE_NAME)
        assertThat(DatabaseOpenGuard.readUserVersion(copy)).isEqualTo(AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION)
    }

    @Test
    fun `production open backs up v10 before the v11 migration and keeps the user data`() {
        helper.createDatabase(DatabaseModule.DATABASE_NAME, 10).use { db ->
            db.execSQL(
                "INSERT INTO play_events (songId, startedAt, msListened, completed, variantMode, stemsAltered, " +
                    "tempoAtPlay, pitchAtPlay) VALUES (1, 1, 1, 1, 'MAIN', 0, 1, 0)",
            )
        }

        val db = provide()
        try {
            assertThat(db.openHelper.writableDatabase.version).isEqualTo(AppDatabase.VERSION)
            db.openHelper.writableDatabase.query("SELECT eventUuid FROM play_events").use {
                assertThat(it.moveToFirst()).isTrue()
                assertThat(it.getString(0)).isNotEmpty()
            }
        } finally {
            db.close()
        }

        val sets = File(context.noBackupFilesDir, DatabaseOpenGuard.BACKUP_DIR_NAME).listFiles().orEmpty()
        assertThat(sets.map { it.name }.single()).endsWith("-v10-to-v${AppDatabase.VERSION}")
        val copy = File(sets.single(), DatabaseModule.DATABASE_NAME)
        assertThat(DatabaseOpenGuard.readUserVersion(copy)).isEqualTo(10)
    }
}
