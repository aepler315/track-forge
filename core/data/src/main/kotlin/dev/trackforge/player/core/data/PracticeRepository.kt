package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeMarker
import dev.trackforge.player.core.model.PracticeState
import kotlinx.coroutines.flow.Flow

/**
 * Practice suite (M3) — saved A-B loops, cue-point markers, and per-song practice settings
 * (playback speed, active loop, resume position). No spec section number exists in-repo for this
 * feature; it's greenfield with no anchor to cite, unlike the rest of the data layer.
 */
interface PracticeRepository {
    fun observeLoops(songId: Long): Flow<List<PracticeLoop>>
    fun observeMarkers(songId: Long): Flow<List<PracticeMarker>>

    /** Never empty — a song with no saved row gets the all-defaults state (speedPct=100, no active loop). */
    fun observeState(songId: Long): Flow<PracticeState>

    suspend fun addLoop(
        songId: Long,
        name: String,
        startMs: Long,
        endMs: Long,
        speedPct: Int = 100,
        playCount: Int = 0,
        colorArgb: Int = PracticeLoop.DEFAULT_COLOR,
    ): Long
    suspend fun updateLoop(songId: Long, loopId: Long, name: String, startMs: Long, endMs: Long, speedPct: Int)
    suspend fun setLoopPlayCount(songId: Long, loopId: Long, playCount: Int)
    suspend fun setLoopColor(songId: Long, loopId: Long, colorArgb: Int)
    suspend fun setLoopName(songId: Long, loopId: Long, name: String)
    suspend fun removeLoop(songId: Long, loopId: Long)

    suspend fun addMarker(
        songId: Long,
        label: String,
        positionMs: Long,
        colorArgb: Int = PracticeLoop.DEFAULT_COLOR,
    ): Long
    suspend fun setMarkerColor(songId: Long, markerId: Long, colorArgb: Int)
    suspend fun setMarkerLabel(songId: Long, markerId: Long, label: String)
    suspend fun removeMarker(songId: Long, markerId: Long)

    /** Sets the loop the player should currently be repeating; null clears it back to whole-song playback. */
    suspend fun setActiveLoop(songId: Long, loopId: Long?)
    suspend fun setSpeed(songId: Long, speedPct: Int)

    suspend fun setPitch(songId: Long, semitones: Int, cents: Int = 0)

    suspend fun setFormantPreserve(songId: Long, preserve: Boolean)
    suspend fun setLastPosition(songId: Long, positionMs: Long)
    suspend fun setBpm(songId: Long, bpm: Float, downbeatOffsetMs: Long)
    suspend fun setTimeSignature(songId: Long, numerator: Int, denominator: Int)
    suspend fun setTrimDb(songId: Long, trimDb: Float)
    suspend fun setNotes(songId: Long, notes: String)
    suspend fun setChannelIso(songId: Long, channelIso: Int)
    suspend fun setMetronomeOn(songId: Long, on: Boolean)

    suspend fun upsertState(state: PracticeState)

    /** Drops loops, markers, and overlay state for [songId]. Saved mix is owned by [LibraryRepository]. */
    suspend fun clearSong(songId: Long)
}
