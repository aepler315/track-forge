package dev.trackforge.player.core.database

import androidx.sqlite.db.SupportSQLiteDatabase

/** Small defensive helpers shared by the hand-written migrations. */
internal object MigrationSupport {

    fun tableExists(db: SupportSQLiteDatabase, table: String): Boolean =
        db.query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use {
            it.moveToFirst()
        }

    fun columns(db: SupportSQLiteDatabase, table: String): Set<String> =
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            buildSet { while (cursor.moveToNext()) add(cursor.getString(nameIndex)) }
        }

    /**
     * `ALTER TABLE ADD COLUMN` only when [column] is absent, so a migration works on every
     * historical shape of [table] (and is idempotent if a previous attempt was interrupted
     * outside a transaction). [definition] is the column type and constraints, e.g.
     * `INTEGER NOT NULL DEFAULT 0`.
     */
    fun addColumnIfMissing(db: SupportSQLiteDatabase, table: String, column: String, definition: String) {
        if (column !in columns(db, table)) {
            db.execSQL("ALTER TABLE `$table` ADD COLUMN `$column` $definition")
        }
    }

    /** SQL list literal of enum names for `IN (...)` / `NOT IN (...)`, built from the live enum. */
    fun <E : Enum<E>> sqlNames(entries: Iterable<E>): String =
        entries.joinToString(",") { "'${it.name}'" }

    /** Rewrites rows whose enum-string [column] is not a current [entries] name to [fallback]. */
    fun <E : Enum<E>> coerceEnum(
        db: SupportSQLiteDatabase,
        table: String,
        column: String,
        entries: Iterable<E>,
        fallback: E,
    ) {
        db.execSQL(
            "UPDATE `$table` SET `$column` = '${fallback.name}' " +
                "WHERE `$column` IS NULL OR `$column` NOT IN (${sqlNames(entries)})",
        )
    }

    /** Deletes rows whose enum-string [column] is not a current [entries] name (regenerable data only). */
    fun <E : Enum<E>> deleteUnknownEnum(db: SupportSQLiteDatabase, table: String, column: String, entries: Iterable<E>) {
        db.execSQL(
            "DELETE FROM `$table` WHERE `$column` IS NULL OR `$column` NOT IN (${sqlNames(entries)})",
        )
    }
}
