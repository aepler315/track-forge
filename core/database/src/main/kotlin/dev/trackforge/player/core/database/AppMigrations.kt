package dev.trackforge.player.core.database

import androidx.room.RoomDatabase
import androidx.room.migration.Migration

/**
 * Registry of all Room schema migrations.
 *
 * Schema JSONs are exported to `core/database/schemas/dev.trackforge.player.core.database.AppDatabase/`
 * on every version bump (room.schemaLocation KSP arg; [AppDatabase.VERSION] currently 9,
 * the first exported schema).
 *
 * Convention for a version bump (all in the same commit):
 *  1. Bump `AppDatabase.VERSION` (e.g. 9 -> 10).
 *  2. Let KSP export the new schema JSON and commit it.
 *  3. Write `Migration(9, 10)` below — hand-written SQL or a `DIFF`-based spec.
 *  4. Register it in [ALL] (ascending, contiguous).
 *  5. Add a `MigrationTestHelper` test (room-testing + Robolectric, pattern already used
 *     by `:core:data` integration tests) that creates a v9 DB from the committed schema,
 *     runs the migration, and validates the v10 schema.
 *
 * There is intentionally NO `fallbackToDestructiveMigration()` on the production builder:
 * an unmapped bump now fails loudly at runtime instead of silently erasing user data,
 * and [AppMigrationsTest] fails at build time when [AppDatabase.VERSION] advances without
 * a contiguous migration chain starting at [FIRST_SHIPPED_SCHEMA_VERSION].
 */
object AppMigrations {

    /** Version of the first exported schema (schemas/.../9.json). Never changes. */
    const val FIRST_SHIPPED_SCHEMA_VERSION = 9

    /**
     * All migrations from [FIRST_SHIPPED_SCHEMA_VERSION] up to [AppDatabase.VERSION],
     * ordered and contiguous. Empty until the first post-9 schema bump.
     */
    val ALL: Array<Migration> = emptyArray()
}