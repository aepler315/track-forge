package dev.trackforge.player.core.data

import dev.trackforge.player.core.database.dao.PracticeLoopDao
import dev.trackforge.player.core.database.dao.PracticeMarkerDao
import dev.trackforge.player.core.database.dao.PracticeStateDao
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeMarker
import dev.trackforge.player.core.model.PracticeState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultPracticeRepository @Inject constructor(
    private val loopDao: PracticeLoopDao,
    private val markerDao: PracticeMarkerDao,
    private val stateDao: PracticeStateDao,
) : PracticeRepository {

    override fun observeLoops(songId: Long): Flow<List<PracticeLoop>> = loopDao.observeBySong(songId)

    override fun observeMarkers(songId: Long): Flow<List<PracticeMarker>> = markerDao.observeBySong(songId)

    override fun observeState(songId: Long): Flow<PracticeState> =
        stateDao.observeBySong(songId).map { it ?: PracticeState(songId = songId) }

    override suspend fun addLoop(songId: Long, name: String, startMs: Long, endMs: Long, speedPct: Int): Long {
        val current = loopDao.getBySong(songId)
        val loop = PracticeLoop(
            songId = songId,
            name = name,
            startMs = startMs,
            endMs = endMs,
            speedPct = speedPct,
            position = current.size,
        )
        loopDao.upsertAll(current + loop)
        return loopDao.getBySong(songId).last().id
    }

    override suspend fun updateLoop(songId: Long, loopId: Long, name: String, startMs: Long, endMs: Long, speedPct: Int) {
        val current = loopDao.getBySong(songId)
        val existing = current.firstOrNull { it.id == loopId } ?: return
        loopDao.upsertAll(listOf(existing.copy(name = name, startMs = startMs, endMs = endMs, speedPct = speedPct)))
    }

    override suspend fun removeLoop(songId: Long, loopId: Long) {
        val remaining = loopDao.getBySong(songId).filterNot { it.id == loopId }
        loopDao.deleteBySong(songId)
        loopDao.upsertAll(remaining.mapIndexed { index, loop -> loop.copy(position = index) })
        val state = stateDao.getBySong(songId)
        if (state?.activeLoopId == loopId) {
            stateDao.upsert(state.copy(activeLoopId = null))
        }
    }

    override suspend fun addMarker(songId: Long, label: String, positionMs: Long): Long {
        val current = markerDao.getBySong(songId)
        val marker = PracticeMarker(songId = songId, label = label, positionMs = positionMs, position = current.size)
        markerDao.upsertAll(current + marker)
        return markerDao.getBySong(songId).last().id
    }

    override suspend fun removeMarker(songId: Long, markerId: Long) {
        val remaining = markerDao.getBySong(songId).filterNot { it.id == markerId }
        markerDao.deleteBySong(songId)
        markerDao.upsertAll(remaining.mapIndexed { index, marker -> marker.copy(position = index) })
    }

    override suspend fun setActiveLoop(songId: Long, loopId: Long?) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        stateDao.upsert(state.copy(activeLoopId = loopId))
    }

    override suspend fun setSpeed(songId: Long, speedPct: Int) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        stateDao.upsert(state.copy(speedPct = speedPct.coerceIn(25, 200)))
    }

    override suspend fun setPitch(songId: Long, semitones: Int, cents: Int) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        stateDao.upsert(
            state.copy(
                pitchSemitones = semitones.coerceIn(-12, 12),
                pitchCents = cents.coerceIn(-100, 100),
            ),
        )
    }

    override suspend fun setFormantPreserve(songId: Long, preserve: Boolean) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        stateDao.upsert(state.copy(formantPreserve = preserve))
    }

    override suspend fun setLastPosition(songId: Long, positionMs: Long) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        stateDao.upsert(state.copy(lastPositionMs = positionMs))
    }
}
