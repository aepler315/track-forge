package dev.trackforge.player.core.database

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import androidx.room.migration.Migration

/**
 * Build-time convention gate: [AppDatabase.VERSION] may only advance if a contiguous
 * migration chain exists from [AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION] (the first
 * exported schema, v9) to the new version. Room exports schema JSONs automatically, so
 * without this test an unmapped bump would sail through KSP — and since the production
 * builder no longer has a destructive fallback, it would crash for every upgrader.
 *
 * Historical (pre-v9) migrations are validated separately: each must land exactly on v9 so the
 * contiguous chain stays anchored there.
 */
class AppMigrationsTest {

    @Test
    fun `every version bump ships a contiguous migration chain from schema v9`() {
        validateChain(AppDatabase.VERSION, AppMigrations.ALL)
    }

    @Test
    fun `guard rejects an unmapped version bump`() {
        assertThrows<AssertionError> {
            validateChain(AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION + 1, emptyArray())
        }
    }

    private fun validateChain(current: Int, migrations: Array<Migration>) {
        assertWithMessage(
            "AppDatabase.VERSION went backwards or is below the first exported schema",
        ).that(current).isAtLeast(AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION)

        if (current == AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION) {
            assertThat(migrations).isEmpty()
            return
        }

        val chain = migrations.sortedBy { it.startVersion }
        assertWithMessage(
            "AppDatabase.VERSION was bumped to $current but no Migration was registered " +
                "in AppMigrations.ALL (see the convention in AppMigrations.kt)",
        ).that(chain).isNotEmpty()

        assertWithMessage(
            "First migration must start at the first shipped schema version " +
                "(${AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION}); pre-v9 schemas belong in " +
                "AppMigrations.HISTORICAL",
        ).that(chain.first().startVersion)
            .isEqualTo(AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION)

        var reached = AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION
        for (migration in chain) {
            assertWithMessage(
                "Migration chain gap: expected a migration starting at $reached, found one " +
                    "starting at ${migration.startVersion}",
            ).that(migration.startVersion).isEqualTo(reached)
            reached = migration.endVersion
        }

        assertWithMessage(
            "Migration chain ends at v$reached but AppDatabase.VERSION is $current",
        ).that(reached).isEqualTo(current)
    }

    @Test
    fun `historical migrations start below v9 and land exactly on v9`() {
        for (migration in AppMigrations.HISTORICAL) {
            assertWithMessage("Historical migration ${migration.startVersion}->${migration.endVersion}")
                .that(migration.startVersion).isLessThan(AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION)
            assertWithMessage("Historical migration ${migration.startVersion}->${migration.endVersion}")
                .that(migration.endVersion).isEqualTo(AppMigrations.FIRST_SHIPPED_SCHEMA_VERSION)
        }
        val starts = AppMigrations.HISTORICAL.map { it.startVersion }
        assertWithMessage("One historical migration per pre-v9 version").that(starts).containsNoDuplicates()
    }

    @Test
    fun `the production builder registers historical plus contiguous migrations`() {
        assertThat(AppMigrations.REGISTERED.toList())
            .containsExactlyElementsIn(AppMigrations.HISTORICAL.toList() + AppMigrations.ALL.toList())
        assertThat(AppMigrations.HISTORICAL.map { it.startVersion }).contains(3)
    }
}
