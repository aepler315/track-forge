package dev.trackforge.player.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Practice suite (M3): loops/markers ordering and reindexing on removal, and the per-song
 * practice state (active loop, speed, resume position) — run against real Room since the
 * remove-then-reindex logic is the same "small list, read-modify-rewrite" shape as
 * QueueRepository/PlaylistRepository and worth verifying against actual persisted order.
 */
@RunWith(RobolectricTestRunner::class)
class PracticeRepositoryRoomIntegrationTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: DefaultPracticeRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = DefaultPracticeRepository(db.practiceLoopDao(), db.practiceMarkerDao(), db.practiceStateDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `loops are ordered by position and reindexed on removal`() = runBlocking {
        repository.addLoop(songId = 1, name = "Intro", startMs = 0, endMs = 5_000)
        repository.addLoop(songId = 1, name = "Solo", startMs = 30_000, endMs = 45_000)
        repository.addLoop(songId = 1, name = "Bridge", startMs = 60_000, endMs = 70_000)

        val loops = repository.observeLoops(1).first()
        assertThat(loops.map { it.name }).containsExactly("Intro", "Solo", "Bridge").inOrder()
        val soloId = loops[1].id

        repository.removeLoop(songId = 1, loopId = soloId)
        val remaining = repository.observeLoops(1).first()
        assertThat(remaining.map { it.name }).containsExactly("Intro", "Bridge").inOrder()
        assertThat(remaining.map { it.position }).containsExactly(0, 1).inOrder()
    }

    @Test
    fun `removing the active loop clears it from practice state`() = runBlocking {
        val loopId = repository.addLoop(songId = 1, name = "Solo", startMs = 30_000, endMs = 45_000)
        repository.setActiveLoop(songId = 1, loopId = loopId)
        assertThat(repository.observeState(1).first().activeLoopId).isEqualTo(loopId)

        repository.removeLoop(songId = 1, loopId = loopId)
        assertThat(repository.observeState(1).first().activeLoopId).isNull()
    }

    @Test
    fun `markers are ordered by position and reindexed on removal`() = runBlocking {
        repository.addMarker(songId = 1, label = "Verse 2", positionMs = 20_000)
        repository.addMarker(songId = 1, label = "Chorus", positionMs = 40_000)

        val markers = repository.observeMarkers(1).first()
        assertThat(markers.map { it.label }).containsExactly("Verse 2", "Chorus").inOrder()

        repository.removeMarker(songId = 1, markerId = markers[0].id)
        val remaining = repository.observeMarkers(1).first()
        assertThat(remaining.map { it.label }).containsExactly("Chorus")
        assertThat(remaining.map { it.position }).containsExactly(0).inOrder()
    }

    @Test
    fun `practice state defaults when no row exists, and persists speed and resume position`() = runBlocking {
        val defaultState = repository.observeState(42).first()
        assertThat(defaultState.songId).isEqualTo(42)
        assertThat(defaultState.speedPct).isEqualTo(100)
        assertThat(defaultState.activeLoopId).isNull()

        repository.setSpeed(songId = 42, speedPct = 75)
        repository.setLastPosition(songId = 42, positionMs = 12_345)

        val state = repository.observeState(42).first()
        assertThat(state.speedPct).isEqualTo(75)
        assertThat(state.lastPositionMs).isEqualTo(12_345)
    }
}
