package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.data.PracticeMemory
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/**
 * §11 practice-memory state owner: the effective per-song practice state, its
 * persistence gate (§9 practice memory), and long-track resume memory (§3.2).
 *
 * Owns only stored/derived practice state — the loop runtime (active loop,
 * pass counting, engine push) stays with the transport controller.
 */
class PracticeCoordinator(
    private val practiceRepository: PracticeRepository,
    private val settings: SettingsRepository,
) {
    private val _effective = MutableStateFlow<PracticeState?>(null)
    val effective: StateFlow<PracticeState?> = _effective.asStateFlow()

    suspend fun memoryOn(): Boolean =
        PracticeMemory.isOn(settings.observeValue(SettingsKeys.PRACTICE_MEMORY).first())

    suspend fun formantDefault(): Boolean =
        settings.observeValue(SettingsKeys.FORMANT_PRESERVE).first().toBooleanStrictOrNull() ?: true

    /**
     * Effective practice state: in-session override, else stored state folded through memory.
     * [tagBpm] (the song's `songs.tagBpm`) seeds an unset BPM (§11 [R11-28], BN-261).
     */
    suspend fun current(songId: Long, tagBpm: Float? = null): PracticeState {
        val sessionState = _effective.value?.takeIf { it.songId == songId }
        if (sessionState != null) return PracticeMemory.withTagBpm(sessionState, tagBpm)
        val stored = try {
            practiceRepository.observeState(songId).first()
        } catch (_: Throwable) {
            PracticeMemory.defaults(songId, formantDefault())
        }
        return PracticeMemory.withTagBpm(PracticeMemory.effective(stored, memoryOn(), formantDefault()), tagBpm)
    }

    /** Publish the in-session state without persisting (refreshActiveLoop stays with the caller). */
    suspend fun publish(state: PracticeState) {
        _effective.value = state
    }

    /** §9: only persist when practice memory is on. */
    suspend fun persist(state: PracticeState) {
        val lastPos = try {
            practiceRepository.observeState(state.songId).first().lastPositionMs
        } catch (_: Throwable) {
            state.lastPositionMs
        }
        practiceRepository.upsertState(state.copy(lastPositionMs = lastPos))
    }

    /**
     * Wipe stored practice for the song and drop the in-session override. The long-track resume
     * position (§9 R9-13) is playback memory, not practice state, so it survives the reset.
     */
    suspend fun resetSong(songId: Long) {
        val lastPos = try {
            practiceRepository.observeState(songId).first().lastPositionMs
        } catch (_: Throwable) {
            0L
        }
        practiceRepository.clearSong(songId)
        if (lastPos > 0L) {
            try {
                practiceRepository.setLastPosition(songId, lastPos)
            } catch (_: Throwable) {
            }
        }
        _effective.value = PracticeMemory.defaults(songId, formantDefault())
    }

    /**
     * Publish a state derived outside the mutate gate (e.g. tap tempo §8.6);
     * [persist] additionally honors the caller's save policy.
     */
    suspend fun adoptTransient(state: PracticeState, persist: Boolean) {
        _effective.value = state
        if (persist && memoryOn()) persist(state)
    }

    /**
     * Load the stored session for a song; returns its loops for the controller's loop runtime.
     * [tagBpm] seeds an unset BPM, so the Practice tools and the count-in agree (BN-261).
     */
    suspend fun loadSession(songId: Long, tagBpm: Float? = null): List<PracticeLoop> {
        val stored = try {
            practiceRepository.observeState(songId).first()
        } catch (_: Throwable) {
            PracticeMemory.defaults(songId, formantDefault())
        }
        _effective.value = PracticeMemory.withTagBpm(PracticeMemory.effective(stored, memoryOn(), formantDefault()), tagBpm)
        return try {
            practiceRepository.observeLoops(songId).first()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** §3.2: resume position for a long track from stored last position, else 0. */
    suspend fun longTrackResumeMs(song: Song, playableDurationMs: Long = song.durationMs): Long {
        val enabled = settings.observeValue(SettingsKeys.LONG_TRACK_MEMORY).first() != "false"
        val minutes = settings.observeValue(SettingsKeys.LONG_TRACK_THRESHOLD_MIN).first()
            .toIntOrNull() ?: LongTrackMemory.DEFAULT_THRESHOLD_MIN
        val last = try {
            practiceRepository.observeState(song.id).first().lastPositionMs
        } catch (_: Throwable) {
            0L
        }
        return LongTrackMemory.resumePositionMs(
            durationMs = playableDurationMs,
            lastPositionMs = last,
            thresholdMs = minutes * 60_000L,
            enabled = enabled,
        ) ?: 0L
    }

    /** §3.2: store the long-track position if it qualifies; swallow storage errors. */
    suspend fun storeLongTrackPosition(song: Song, positionMs: Long, playableDurationMs: Long = song.durationMs) {
        val enabled = settings.observeValue(SettingsKeys.LONG_TRACK_MEMORY).first() != "false"
        val minutes = settings.observeValue(SettingsKeys.LONG_TRACK_THRESHOLD_MIN).first()
            .toIntOrNull() ?: LongTrackMemory.DEFAULT_THRESHOLD_MIN
        val stored = LongTrackMemory.storePositionMs(
            durationMs = playableDurationMs,
            positionMs = positionMs,
            thresholdMs = minutes * 60_000L,
            enabled = enabled,
        ) ?: return
        try {
            practiceRepository.setLastPosition(song.id, stored)
        } catch (_: Throwable) {
        }
    }
}