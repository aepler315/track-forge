package dev.trackforge.player.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.PracticeState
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
    fun `loop and marker names can be renamed and blank is rejected`() = runBlocking {
        val loopId = repository.addLoop(songId = 1, name = "Intro", startMs = 0, endMs = 1_000)
        val markerId = repository.addMarker(songId = 1, label = "Cue", positionMs = 500)

        repository.setLoopName(1, loopId, "  Solo   lick  ")
        repository.setMarkerLabel(1, markerId, " Chorus ")
        assertThat(repository.observeLoops(1).first().single().name).isEqualTo("Solo lick")
        assertThat(repository.observeMarkers(1).first().single().label).isEqualTo("Chorus")

        repository.setLoopName(1, loopId, "   ")
        repository.setMarkerLabel(1, markerId, "")
        assertThat(repository.observeLoops(1).first().single().name).isEqualTo("Solo lick")
        assertThat(repository.observeMarkers(1).first().single().label).isEqualTo("Chorus")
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

    @Test
    fun `clear song drops loops markers and overlay`() = runBlocking {
        val loopId = repository.addLoop(songId = 1, name = "Lick", startMs = 0, endMs = 1_000)
        repository.addMarker(songId = 1, label = "Cue", positionMs = 500)
        repository.setSpeed(songId = 1, speedPct = 80)
        repository.setNotes(songId = 1, notes = "solo")
        repository.setActiveLoop(songId = 1, loopId = loopId)

        repository.clearSong(1)

        assertThat(repository.observeLoops(1).first()).isEmpty()
        assertThat(repository.observeMarkers(1).first()).isEmpty()
        val state = repository.observeState(1).first()
        assertThat(state.speedPct).isEqualTo(100)
        assertThat(state.notes).isEmpty()
        assertThat(state.activeLoopId).isNull()
    }

    @Test
    fun `loop play count and color persist`() = runBlocking {
        val id = repository.addLoop(
            songId = 1,
            name = "Lick",
            startMs = 1_000,
            endMs = 2_000,
            playCount = 4,
            colorArgb = 0xFFE53935.toInt(),
        )
        val saved = repository.observeLoops(1).first().single()
        assertThat(saved.id).isEqualTo(id)
        assertThat(saved.playCount).isEqualTo(4)
        assertThat(saved.colorArgb).isEqualTo(0xFFE53935.toInt())

        repository.setLoopPlayCount(1, id, 0)
        repository.setLoopColor(1, id, 0xFF43A047.toInt())
        val updated = repository.observeLoops(1).first().single()
        assertThat(updated.playCount).isEqualTo(0)
        assertThat(updated.colorArgb).isEqualTo(0xFF43A047.toInt())
    }

    @Test
    fun `practice overlay fields persist bpm trim notes and isolation`() = runBlocking {
        repository.setBpm(songId = 7, bpm = 96f, downbeatOffsetMs = 120)
        repository.setTrimDb(songId = 7, trimDb = -3.5f)
        repository.setNotes(songId = 7, notes = "bridge is in 7/8")
        repository.setChannelIso(songId = 7, channelIso = PracticeState.ISO_RIGHT)
        repository.setMetronomeOn(songId = 7, on = true)

        val state = repository.observeState(7).first()
        assertThat(state.bpm).isEqualTo(96f)
        assertThat(state.downbeatOffsetMs).isEqualTo(120L)
        assertThat(state.trimDb).isEqualTo(-3.5f)
        assertThat(state.notes).isEqualTo("bridge is in 7/8")
        assertThat(state.channelIso).isEqualTo(PracticeState.ISO_RIGHT)
        assertThat(state.metronomeOn).isTrue()
    }

    @Test
    fun `every practice state write stamps updatedAt`() = runBlocking<Unit> {
        var now = 1_000L
        repository.clock = { now }
        repository.setSpeed(songId = 7, speedPct = 80)
        assertThat(repository.observeState(7).first().updatedAt).isEqualTo(1_000L)

        now = 2_500L
        repository.setNotes(songId = 7, notes = "watch the bends")
        assertThat(repository.observeState(7).first().updatedAt).isEqualTo(2_500L)

        now = 4_000L
        repository.upsertState(PracticeState(songId = 7, speedPct = 90, updatedAt = 1L))
        assertThat(repository.observeState(7).first().updatedAt).isEqualTo(4_000L)
    }
}
