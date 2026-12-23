package dev.trackforge.player.core.database

import androidx.room.migration.Migration

/**
 * Registry of all Room schema migrations.
 *
 * Schema JSONs are exported to `core/database/schemas/dev.trackforge.player.core.database.AppDatabase/`
 * on every version bump (room.schemaLocation KSP arg). v9 is the first exported (shipped)
 * schema; `3.json` there is a reconstructed historical schema (see [HISTORICAL]).
 *
 * Convention for a version bump (all in the same commit):
 *  1. Bump `AppDatabase.VERSION` (e.g. 10 -> 11).
 *  2. Let KSP export the new schema JSON and commit it.
 *  3. Write `Migration(10, 11)` — hand-written SQL or a `DIFF`-based spec.
 *  4. Register it in [ALL] (ascending, contiguous).
 *  5. Add a `MigrationTestHelper` test (room-testing + Robolectric, see
 *     `AppMigrationsRoomTest`) that creates the previous version from its committed schema,
 *     runs the migration, and validates the new schema.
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
     * ordered and contiguous.
     */
    val ALL: Array<Migration> = arrayOf(Migration9To10, Migration10To11, Migration11To12, Migration12To13)

    /**
     * Migrations from pre-v9 dev-build schemas onto [FIRST_SHIPPED_SCHEMA_VERSION]; each ends at
     * exactly v9 so Room continues through [ALL]. Only v3 is supported (both of its historical
     * shapes, reconstructed from git). v1/v2 were superseded within days and have no path
     * (plan v1.1 §4.1 [R4.1-10]); opening one fails loudly instead of wiping data.
     */
    val HISTORICAL: Array<Migration> = arrayOf(Migration3To9)

    /** Everything the production builder registers. */
    val REGISTERED: Array<Migration> get() = HISTORICAL + ALL
}
