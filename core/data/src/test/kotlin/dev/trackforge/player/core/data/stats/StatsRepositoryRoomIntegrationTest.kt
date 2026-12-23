package dev.trackforge.player.core.data.stats

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.DailyStat
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.SongCounter
import dev.trackforge.player.core.settings.DefaultSettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StatsRepositoryRoomIntegrationTest {

    private lateinit var db: AppDatabase
    private lateinit var settings: DefaultSettingsRepository
    private lateinit var repository: DefaultStatsRepository
    private var folderId = 0L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = DefaultSettingsRepository(db.settingsDao())
        repository = DefaultStatsRepository(db.playEventDao(), db.dailyStatsDao(), db.songDao(), db.folderDao(), settings)
        folderId = runBlocking { db.folderDao().upsert(Folder(rootId = 1, relPath = "")) }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun insertSong(fileName: String, durationMs: Long, inFolder: Long = folderId): Long =
        db.songDao().upsert(
            Song(
                folderId = inFolder,
                normKey = fileName.lowercase(),
                fileName = fileName,
                docUri = "doc://$fileName",
                title = fileName.substringBeforeLast('.'),
                artist = null,
                albumArtist = null,
                album = null,
                durationMs = durationMs,
            ),
        )

    @Test
    fun `counting rule - half listened or four minutes counts, less does not`() = runBlocking<Unit> {
        val shortSong = insertSong("Short.flac", durationMs = 200_000) // 3:20
        val longSong = insertSong("Long.flac", durationMs = 600_000) // 10:00

        // 50% of a 200s song → counts via the percent rule.
        repository.recordPlayEvent(PlayEventRequest(songId = shortSong, startedAt = 1_000, msListened = 100_000))
        // 30% of the same song, under 4 min → does not count.
        repository.recordPlayEvent(PlayEventRequest(songId = shortSong, startedAt = 2_000, msListened = 60_000))
        // 40% of a 10-minute song but >= 4 minutes → counts via the absolute rule.
        repository.recordPlayEvent(PlayEventRequest(songId = longSong, startedAt = 3_000, msListened = 240_000))

        val events = repository.observeEventsForSong(shortSong).first() + repository.observeEventsForSong(longSong).first()
        assertThat(events.filter { it.completed }.map { it.startedAt }).containsExactly(1_000L, 3_000L)
        assertThat(events.filterNot { it.completed }.map { it.startedAt }).containsExactly(2_000L)
    }

    @Test
    fun `events record a unique uuid, the end reason and the local offset`() = runBlocking<Unit> {
        val songId = insertSong("Tune.flac", durationMs = 200_000)
        repository.recordPlayEvent(
            PlayEventRequest(songId = songId, startedAt = 1_000, msListened = 5_000, skippedAtMs = 5_000,
                endReason = dev.trackforge.player.core.model.PlayEndReason.SKIP),
        )
        repository.recordPlayEvent(
            PlayEventRequest(songId = songId, startedAt = 2_000, msListened = 200_000,
                endReason = dev.trackforge.player.core.model.PlayEndReason.NATURAL),
        )

        val events = repository.observeEventsForSong(songId).first().sortedBy { it.startedAt }
        assertThat(events.map { it.endReason }).containsExactly(
            dev.trackforge.player.core.model.PlayEndReason.SKIP,
            dev.trackforge.player.core.model.PlayEndReason.NATURAL,
        ).inOrder()
        assertThat(events.map { it.eventUuid }.toSet()).hasSize(2)
        assertThat(events.first().tzOffsetMin).isEqualTo(java.util.TimeZone.getDefault().getOffset(1_000L) / 60_000)
    }

    @Test
    fun `counting thresholds are read from settings, not hardcoded`() = runBlocking {
        val songId = insertSong("Tune.flac", durationMs = 200_000)
        settings.setStatsCountThresholdPercent(90)
        settings.setStatsCountThresholdMinutes(60) // effectively disable the absolute rule too

        repository.recordPlayEvent(PlayEventRequest(songId = songId, startedAt = 1_000, msListened = 100_000))

        // 50% listened would count under defaults; must not under the raised thresholds.
        assertThat(repository.observeEventsForSong(songId).first().single().completed).isFalse()
    }

    @Test
    fun `incognito and EXCL_STATS events write no rows at all`() = runBlocking {
        val normalSong = insertSong("Normal.flac", durationMs = 200_000)
        val excludedFolder = db.folderDao().upsert(
            Folder(rootId = 1, relPath = "NoStats", flags = FolderFlag.EXCL_STATS.bit),
        )
        val excludedSong = insertSong("Hidden.flac", durationMs = 200_000, inFolder = excludedFolder)

        repository.recordPlayEvent(PlayEventRequest(songId = normalSong, startedAt = 1_000, msListened = 150_000, incognito = true))
        repository.recordPlayEvent(PlayEventRequest(songId = excludedSong, startedAt = 2_000, msListened = 150_000))

        assertThat(db.playEventDao().count()).isEqualTo(0)
    }

    @Test
    fun `rollupDay aggregates per song and is idempotent`() = runBlocking {
        val songA = insertSong("A.flac", durationMs = 200_000)
        val songB = insertSong("B.flac", durationMs = 200_000)
        val dayStart = 1_000_000L
        val dayEnd = dayStart + 86_400_000L

        // Two counted plays of A, one uncounted skip of B, all inside the window...
        repository.recordPlayEvent(PlayEventRequest(songId = songA, startedAt = dayStart + 1, msListened = 150_000))
        repository.recordPlayEvent(PlayEventRequest(songId = songA, startedAt = dayStart + 2, msListened = 150_000))
        repository.recordPlayEvent(PlayEventRequest(songId = songB, startedAt = dayStart + 3, msListened = 30_000, skippedAtMs = 30_000))
        // ...and one event on the next day that must not leak in.
        repository.recordPlayEvent(PlayEventRequest(songId = songA, startedAt = dayEnd + 1, msListened = 150_000))

        repository.rollupDay("2026-07-04", dayStart, dayEnd)
        repository.rollupDay("2026-07-04", dayStart, dayEnd) // idempotent re-run

        val rows = db.dailyStatsDao().getByDate("2026-07-04")
        assertThat(rows).hasSize(2) // song A, song B; no global row (§4)

        val rowA = rows.single { it.songId == songA }
        assertThat(rowA.plays).isEqualTo(2)
        assertThat(rowA.skips).isEqualTo(0)
        assertThat(rowA.msListened).isEqualTo(300_000)

        val rowB = rows.single { it.songId == songB }
        assertThat(rowB.plays).isEqualTo(0)
        assertThat(rowB.skips).isEqualTo(1)
    }

    /** §7 [R7-12]: the counters move with the event, so nothing has to classify events later. */
    @Test
    fun `recording events keeps song_counters equal to a rebuild from play_events`() = runBlocking<Unit> {
        val song = insertSong("A.flac", durationMs = 200_000)
        repository.recordPlayEvent(PlayEventRequest(songId = song, startedAt = 100, msListened = 5_000, skippedAtMs = 5_000))
        assertThat(db.songCounterDao().get(song)).isEqualTo(SongCounter(song, playCount = 0, skipCount = 1))

        repository.recordPlayEvent(PlayEventRequest(songId = song, startedAt = 300, msListened = 150_000))
        // Skipped after it counted: a play, not a skip ([R4-09]).
        repository.recordPlayEvent(PlayEventRequest(songId = song, startedAt = 200, msListened = 150_000, skippedAtMs = 150_000))
        val expected = SongCounter(song, playCount = 2, skipCount = 1, firstPlayedAt = 200, lastPlayedAt = 300)
        assertThat(db.songCounterDao().get(song)).isEqualTo(expected)

        db.songCounterDao().rebuildAll()
        assertThat(db.songCounterDao().getAll()).containsExactly(expected)
    }

    @Test
    fun `play counts by song are aggregated in SQL across days`() = runBlocking<Unit> {
        db.dailyStatsDao().insertAll(
            listOf(
                DailyStat(dateLocal = "2026-07-01", songId = 1, plays = 2, msListened = 1, skips = 0),
                DailyStat(dateLocal = "2026-07-02", songId = 1, plays = 3, msListened = 1, skips = 0),
                DailyStat(dateLocal = "2026-07-02", songId = 2, plays = 1, msListened = 1, skips = 0),
            ),
        )
        assertThat(repository.observePlayCountsBySong().first()).containsExactly(1L, 5, 2L, 1)
    }
}
