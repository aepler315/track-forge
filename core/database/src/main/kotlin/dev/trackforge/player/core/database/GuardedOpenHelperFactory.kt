package dev.trackforge.player.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper

/**
 * Runs [guard] once, right before the first real open of the database file, instead of at
 * injection time (§21.1 [R21.1-10], BN-210).
 *
 * Room never opens its database on the main thread (main-thread queries throw), so the guard's
 * file reads ([DatabaseOpenGuard]: header/WAL version read, pre-migration backup) land on the
 * query executor that opens first. Hilt can then build the [AppDatabase] singleton on the main
 * thread during `Application.onCreate` without touching the disk.
 *
 * The guard still runs before SQLite or Room touch the file, so [R4.1-04] (downgrade refusal) and
 * [R4.1-05] (backup before any migration) keep their order. A guard that throws is retried on the
 * next open: a refused database is never opened.
 */
internal class GuardedOpenHelperFactory(
    private val delegate: SupportSQLiteOpenHelper.Factory,
    private val guard: () -> Unit,
) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
        GuardedOpenHelper(delegate.create(configuration), guard)
}

internal class GuardedOpenHelper(
    private val delegate: SupportSQLiteOpenHelper,
    private val guard: () -> Unit,
) : SupportSQLiteOpenHelper by delegate {

    @Volatile
    private var passed = false

    @Volatile
    private var opened = false

    /**
     * The first open (guard + SQLite open + migrations) runs under this helper's monitor. Room
     * checks `inTransaction()` on the caller's thread (often main) as soon as it has seen the
     * database open, which can be while the opening thread is still finishing; without the
     * monitor that caller re-entered the framework helper's open path and touched its lock file
     * on the main thread. Now it waits here (no disk access) and then finds the database open.
     */
    private inline fun open(get: () -> SupportSQLiteDatabase): SupportSQLiteDatabase {
        if (opened) return get()
        synchronized(this) {
            if (!passed) {
                guard()
                passed = true
            }
            val database = get()
            opened = true
            return database
        }
    }

    override val writableDatabase: SupportSQLiteDatabase
        get() = open { delegate.writableDatabase }

    override val readableDatabase: SupportSQLiteDatabase
        get() = open { delegate.readableDatabase }
}
