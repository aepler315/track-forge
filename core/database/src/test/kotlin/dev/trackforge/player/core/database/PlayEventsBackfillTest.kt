package dev.trackforge.player.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.util.TimeZone

/**
 * 10 → 11 `play_events` backfill on a large synthetic history (§4.1 [R4.1-08], Decision #13):
 * SQL-side v4 eventUuids and ranged tzOffsetMin updates, one statement per offset span.
 */
@RunWith(RobolectricTestRunner::class)
class PlayEventsBackfillTest {

    private val dbName = "backfill-test.db"
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
    }

    @Test
    fun `a large legacy history gets unique v4 uuids and per-row DST offsets`() {
        val previous = TimeZone.getDefault()
        val zone = TimeZone.getTimeZone("America/New_York")
        TimeZone.setDefault(zone)
        try {
            // 2023-01-01T00:00Z, then one event every 15 min for ~3.4 years: both sides of 7 DST
            // transitions, including events inside the transition hours.
            val start = 1_672_531_200_000L
            val step = 15 * 60_000L
            val rows = 120_000
            helper.createDatabase(dbName, 10).use { db ->
                db.execSQL(
                    "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < ${rows - 1}) " +
                        "INSERT INTO play_events (songId, startedAt, msListened, completed, skippedAtMs, variantMode, " +
                        "stemsAltered, tempoAtPlay, pitchAtPlay) " +
                        "SELECT 1, $start + i * $step, 1000, 1, NULL, 'MAIN', 0, 1, 0 FROM n",
                )
            }

            val begun = System.nanoTime()
            val db = helper.runMigrationsAndValidate(dbName, 11, true, *AppMigrations.ALL)
            val elapsedMs = (System.nanoTime() - begun) / 1_000_000

            db.query(
                "SELECT COUNT(*), COUNT(DISTINCT eventUuid), SUM(eventUuid = '' OR eventUuid IS NULL) FROM play_events",
            ).use {
                it.moveToFirst()
                assertThat(it.getInt(0)).isEqualTo(rows)
                assertThat(it.getInt(1)).isEqualTo(rows)
                assertThat(it.getInt(2)).isEqualTo(0)
            }
            val v4 = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
            var checked = 0
            db.query("SELECT startedAt, tzOffsetMin, eventUuid FROM play_events").use {
                while (it.moveToNext()) {
                    val startedAt = it.getLong(0)
                    assertThat(it.getInt(1)).isEqualTo(zone.getOffset(startedAt) / 60_000)
                    val uuid = it.getString(2)
                    assertThat(v4.matches(uuid)).isTrue()
                    assertThat(java.util.UUID.fromString(uuid).version()).isEqualTo(4)
                    checked++
                }
            }
            assertThat(checked).isEqualTo(rows)
            // Both offsets appear: the history spans winter (−300) and summer (−240) time.
            db.query("SELECT DISTINCT tzOffsetMin FROM play_events ORDER BY tzOffsetMin").use {
                val offsets = buildList { while (it.moveToNext()) add(it.getInt(0)) }
                assertThat(offsets).containsExactly(-300, -240).inOrder()
            }
            // Generous bound: the old per-row loop compiled one statement per event.
            assertThat(elapsedMs).isLessThan(60_000L)
            db.close()
        } finally {
            TimeZone.setDefault(previous)
        }
    }

    @Test
    fun `offset spans split exactly at each transition and cover the range`() {
        val zone = ZoneId.of("Europe/Berlin")
        // 2024-01-01Z .. 2024-12-31Z: CET → CEST on 2024-03-31 01:00Z, back on 2024-10-27 01:00Z.
        val from = 1_704_067_200_000L
        val to = 1_735_603_200_000L
        val spans = Migration10To11.offsetSpans(zone, from, to)
        assertThat(spans.map { it.offsetMin }).containsExactly(60, 120, 60).inOrder()
        assertThat(spans.first().fromMs).isEqualTo(from)
        assertThat(spans.last().toMs).isEqualTo(to)
        assertThat(spans[0].toMs + 1).isEqualTo(1_711_846_800_000L)
        assertThat(spans[1].toMs + 1).isEqualTo(1_729_990_800_000L)
        spans.zipWithNext().forEach { (a, b) -> assertThat(b.fromMs).isEqualTo(a.toMs + 1) }

        val fixed = Migration10To11.offsetSpans(ZoneId.of("UTC"), from, to)
        assertThat(fixed).containsExactly(Migration10To11.OffsetSpan(from, to, 0))
        // A single-instant history is one span.
        assertThat(Migration10To11.offsetSpans(zone, from, from)).hasSize(1)
    }
}
