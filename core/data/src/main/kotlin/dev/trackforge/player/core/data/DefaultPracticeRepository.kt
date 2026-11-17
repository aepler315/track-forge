package dev.trackforge.player.core.data

import dev.trackforge.player.core.common.PracticeName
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

    /** Wall clock for `practice_state.updatedAt` (§4); swappable in tests. */
    internal var clock: () -> Long = System::currentTimeMillis

    /** Every practice_state write goes through here so `updatedAt` is always stamped (§4). */
    private suspend fun save(state: PracticeState) {
        stateDao.upsert(state.copy(updatedAt = clock()))
    }

    override fun observeLoops(songId: Long): Flow<List<PracticeLoop>> = loopDao.observeBySong(songId)

    override fun observeMarkers(songId: Long): Flow<List<PracticeMarker>> = markerDao.observeBySong(songId)

    override fun observeState(songId: Long): Flow<PracticeState> =
        stateDao.observeBySong(songId).map { it ?: PracticeState(songId = songId) }

    override suspend fun addLoop(
        songId: Long,
        name: String,
        startMs: Long,
        endMs: Long,
        speedPct: Int,
        playCount: Int,
        colorArgb: Int,
    ): Long {
        val current = loopDao.getBySong(songId)
        val loop = PracticeLoop(
            songId = songId,
            name = name,
            startMs = startMs,
            endMs = endMs,
            speedPct = speedPct,
            playCount = playCount.coerceAtLeast(0),
            colorArgb = colorArgb,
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

    override suspend fun setLoopPlayCount(songId: Long, loopId: Long, playCount: Int) {
        val current = loopDao.getBySong(songId)
        val existing = current.firstOrNull { it.id == loopId } ?: return
        loopDao.upsertAll(listOf(existing.copy(playCount = playCount.coerceAtLeast(0))))
    }

    override suspend fun setLoopColor(songId: Long, loopId: Long, colorArgb: Int) {
        val current = loopDao.getBySong(songId)
        val existing = current.firstOrNull { it.id == loopId } ?: return
        loopDao.upsertAll(listOf(existing.copy(colorArgb = colorArgb)))
    }

    override suspend fun setLoopName(songId: Long, loopId: Long, name: String) {
        val current = loopDao.getBySong(songId)
        val existing = current.firstOrNull { it.id == loopId } ?: return
        val next = PracticeName.normalize(name, existing.name)
        if (next == existing.name) return
        loopDao.upsertAll(listOf(existing.copy(name = next)))
    }

    override suspend fun removeLoop(songId: Long, loopId: Long) {
        val remaining = loopDao.getBySong(songId).filterNot { it.id == loopId }
        loopDao.deleteBySong(songId)
        loopDao.upsertAll(remaining.mapIndexed { index, loop -> loop.copy(position = index) })
        val state = stateDao.getBySong(songId)
        if (state?.activeLoopId == loopId) {
            save(state.copy(activeLoopId = null))
        }
    }

    override suspend fun addMarker(songId: Long, label: String, positionMs: Long, colorArgb: Int): Long {
        val current = markerDao.getBySong(songId)
        val marker = PracticeMarker(
            songId = songId,
            label = label,
            positionMs = positionMs,
            colorArgb = colorArgb,
            position = current.size,
        )
        markerDao.upsertAll(current + marker)
        return markerDao.getBySong(songId).last().id
    }

    override suspend fun setMarkerColor(songId: Long, markerId: Long, colorArgb: Int) {
        val current = markerDao.getBySong(songId)
        val existing = current.firstOrNull { it.id == markerId } ?: return
        markerDao.upsertAll(listOf(existing.copy(colorArgb = colorArgb)))
    }

    override suspend fun setMarkerLabel(songId: Long, markerId: Long, label: String) {
        val current = markerDao.getBySong(songId)
        val existing = current.firstOrNull { it.id == markerId } ?: return
        val next = PracticeName.normalize(label, existing.label)
        if (next == existing.label) return
        markerDao.upsertAll(listOf(existing.copy(label = next)))
    }

    override suspend fun removeMarker(songId: Long, markerId: Long) {
        val remaining = markerDao.getBySong(songId).filterNot { it.id == markerId }
        markerDao.deleteBySong(songId)
        markerDao.upsertAll(remaining.mapIndexed { index, marker -> marker.copy(position = index) })
    }

    override suspend fun setActiveLoop(songId: Long, loopId: Long?) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        save(state.copy(activeLoopId = loopId))
    }

    override suspend fun setSpeed(songId: Long, speedPct: Int) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        save(state.copy(speedPct = speedPct.coerceIn(25, 200)))
    }

    override suspend fun setPitch(songId: Long, semitones: Int, cents: Int) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        save(
            state.copy(
                pitchSemitones = semitones.coerceIn(-12, 12),
                pitchCents = cents.coerceIn(-100, 100),
            ),
        )
    }

    override suspend fun setFormantPreserve(songId: Long, preserve: Boolean) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        save(state.copy(formantPreserve = preserve))
    }

    override suspend fun setLastPosition(songId: Long, positionMs: Long) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        save(state.copy(lastPositionMs = positionMs))
    }

    override suspend fun setBpm(songId: Long, bpm: Float, downbeatOffsetMs: Long) {
        mutate(songId) {
            it.copy(
                bpm = bpm.coerceIn(30f, 300f),
                downbeatOffsetMs = downbeatOffsetMs.coerceAtLeast(0L),
            )
        }
    }

    override suspend fun setTimeSignature(songId: Long, numerator: Int, denominator: Int) {
        mutate(songId) {
            it.copy(
                timeSigNum = numerator.coerceIn(1, 16),
                timeSigDen = denominator.coerceIn(1, 16),
            )
        }
    }

    override suspend fun setTrimDb(songId: Long, trimDb: Float) {
        mutate(songId) { it.copy(trimDb = trimDb.coerceIn(-15f, 15f)) }
    }

    override suspend fun setNotes(songId: Long, notes: String) {
        mutate(songId) { it.copy(notes = notes) }
    }

    override suspend fun setChannelIso(songId: Long, channelIso: Int) {
        mutate(songId) { it.copy(channelIso = channelIso.coerceIn(0, 2)) }
    }

    override suspend fun setMetronomeOn(songId: Long, on: Boolean) {
        mutate(songId) { it.copy(metronomeOn = on) }
    }

    override suspend fun upsertState(state: PracticeState) {
        save(state)
    }

    override suspend fun clearSong(songId: Long) {
        loopDao.deleteBySong(songId)
        markerDao.deleteBySong(songId)
        stateDao.deleteBySong(songId)
    }

    private suspend fun mutate(songId: Long, transform: (PracticeState) -> PracticeState) {
        val state = stateDao.getBySong(songId) ?: PracticeState(songId = songId)
        save(transform(state))
    }
}
