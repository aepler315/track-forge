package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.ReplayGain
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.engine.audio.DspConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Live transport session over the explicit queue (§9). Persists position into [PlaybackState]
 * periodically; [isPlaying] is session-only (resume-on-launch restores paused — §19.3).
 *
 * Does not yet implement shuffle pools, auto-continue into context, gapless, or crossfade —
 * those land with the real engine. Sequential next/prev + repeat off/queue/one are wired now.
 */
@Singleton
class PlaybackController @Inject constructor(
    private val queueRepository: QueueRepository,
    private val audioEngine: AudioEngine,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val playWhenReady = MutableStateFlow(false)
    private var lastPersistedPositionMs: Long = -1L

    /** Combined UI/session snapshot used by Now Playing and the Media3 adapter. */
    val session: StateFlow<PlaybackSession> = combine(
        queueRepository.observeQueueWithSongs(),
        queueRepository.observePlaybackState(),
        audioEngine.state,
        playWhenReady,
    ) { entries, playbackState, engine, whenReady ->
        val current = entries.firstOrNull { it.queueItem.id == playbackState.currentQueueItemId }
        PlaybackSession(
            currentEntry = current,
            queue = entries,
            playbackState = playbackState,
            isPlaying = engine.isPlaying,
            positionMs = if (engine.preparedUri != null) engine.positionMs else playbackState.positionMs,
            durationMs = current?.song?.durationMs?.takeIf { it > 0 } ?: engine.durationMs,
            playWhenReady = whenReady,
        )
    }.stateIn(scope, SharingStarted.Eagerly, PlaybackSession())

    init {
        // Load the current queue item into the engine when the current id changes.
        scope.launch {
            queueRepository.observePlaybackState()
                .map { it.currentQueueItemId }
                .distinctUntilChanged()
                .collect { currentId ->
                    if (currentId == null) {
                        audioEngine.release()
                        return@collect
                    }
                    val entry = queueRepository.observeQueueWithSongs().first()
                        .firstOrNull { it.queueItem.id == currentId }
                    if (entry == null) {
                        audioEngine.release()
                        return@collect
                    }
                    val savedPosition = queueRepository.observePlaybackState().first().positionMs
                    prepareEntry(entry, savedPosition)
                    if (playWhenReady.value) {
                        audioEngine.play()
                    }
                }
        }

        // Track-end → advance according to repeat mode.
        scope.launch {
            audioEngine.state
                .map { it.ended }
                .distinctUntilChanged()
                .collect { ended ->
                    if (ended) onTrackEnded()
                }
        }

        // Persist position while playing so process death can restore it.
        scope.launch {
            audioEngine.state
                .map { it.positionMs to it.isPlaying }
                .distinctUntilChanged()
                .collect { (positionMs, isPlaying) ->
                    if (!isPlaying) return@collect
                    if (lastPersistedPositionMs >= 0 &&
                        abs(positionMs - lastPersistedPositionMs) < POSITION_PERSIST_QUANTUM_MS
                    ) {
                        return@collect
                    }
                    val currentId = queueRepository.observePlaybackState().first().currentQueueItemId
                        ?: return@collect
                    lastPersistedPositionMs = positionMs
                    queueRepository.setCurrentItem(currentId, positionMs)
                }
        }
    }

    /** Tap-to-play: front of queue + become current + start (§18.1). */
    fun playSong(songId: Long) {
        scope.launch {
            playWhenReady.value = true
            queueRepository.playNow(songId)
        }
    }

    /** Jump to an existing queue row and start. */
    fun playQueueItem(queueItemId: Long) {
        scope.launch {
            playWhenReady.value = true
            val state = queueRepository.observePlaybackState().first()
            if (state.currentQueueItemId == queueItemId) {
                audioEngine.seekTo(0L)
                audioEngine.play()
            } else {
                queueRepository.setCurrentItem(queueItemId, positionMs = 0L)
            }
        }
    }

    fun play() {
        scope.launch {
            playWhenReady.value = true
            ensurePrepared()
            audioEngine.play()
        }
    }

    fun pause() {
        playWhenReady.value = false
        audioEngine.pause()
        scope.launch { persistPositionNow() }
    }

    fun togglePlayPause() {
        if (audioEngine.state.value.isPlaying) pause() else play()
    }

    fun seekTo(positionMs: Long) {
        audioEngine.seekTo(positionMs)
        scope.launch { persistPositionNow() }
    }

    fun skipToNext() {
        scope.launch {
            val entries = queueRepository.observeQueueWithSongs().first()
            if (entries.isEmpty()) return@launch
            val state = queueRepository.observePlaybackState().first()
            val index = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
            val nextIndex = when {
                index < 0 -> 0
                index + 1 < entries.size -> index + 1
                state.repeatMode == RepeatMode.QUEUE -> 0
                else -> return@launch
            }
            jumpToIndex(entries, nextIndex)
        }
    }

    fun skipToPrevious() {
        scope.launch {
            val enginePos = audioEngine.state.value.positionMs
            // Common player UX: restart current track if more than 3s in.
            if (enginePos > RESTART_THRESHOLD_MS) {
                seekTo(0L)
                return@launch
            }
            val entries = queueRepository.observeQueueWithSongs().first()
            if (entries.isEmpty()) return@launch
            val state = queueRepository.observePlaybackState().first()
            val index = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
            val prevIndex = when {
                index > 0 -> index - 1
                state.repeatMode == RepeatMode.QUEUE -> entries.lastIndex
                else -> {
                    seekTo(0L)
                    return@launch
                }
            }
            jumpToIndex(entries, prevIndex)
        }
    }

    fun stop() {
        playWhenReady.value = false
        audioEngine.pause()
        scope.launch {
            persistPositionNow()
            audioEngine.release()
        }
    }

    private suspend fun jumpToIndex(entries: List<QueueEntry>, index: Int) {
        playWhenReady.value = true
        val target = entries[index]
        val state = queueRepository.observePlaybackState().first()
        if (state.currentQueueItemId == target.queueItem.id) {
            // Same row (e.g. single-item queue wrap): collector won't re-fire.
            queueRepository.setCurrentItem(target.queueItem.id, positionMs = 0L)
            audioEngine.seekTo(0L)
            audioEngine.play()
        } else {
            queueRepository.setCurrentItem(target.queueItem.id, positionMs = 0L)
        }
    }

    private suspend fun onTrackEnded() {
        val state = queueRepository.observePlaybackState().first()
        when (state.repeatMode) {
            RepeatMode.ONE -> {
                audioEngine.seekTo(0L)
                if (playWhenReady.value) audioEngine.play()
            }
            RepeatMode.OFF, RepeatMode.QUEUE -> {
                val entries = queueRepository.observeQueueWithSongs().first()
                val index = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
                val hasNext = index >= 0 && index + 1 < entries.size
                when {
                    hasNext -> skipToNext()
                    state.repeatMode == RepeatMode.QUEUE && entries.isNotEmpty() -> skipToNext()
                    else -> {
                        playWhenReady.value = false
                        persistPositionNow()
                    }
                }
            }
        }
    }

    private suspend fun prepareEntry(entry: QueueEntry, startPositionMs: Long) {
        val song = entry.song
        if (song.missing) {
            Timber.w("Skipping missing song id=%s uri=%s", song.id, song.docUri)
            return
        }
        lastPersistedPositionMs = -1L
        applyDspForSong(song)
        audioEngine.prepare(song.docUri, song.durationMs, startPositionMs)
    }

    /** Resolve §8.8 RG + §19.4 limiter/dither defaults into the native bus. */
    private suspend fun applyDspForSong(song: Song) {
        val mode = ReplayGain.parseMode(settings.observeValue("audio.replayGainMode").first())
        val rg = ReplayGain.resolve(
            mode = mode,
            trackGainDb = song.rgTrackGain,
            trackPeak = song.rgTrackPeak,
            albumGainDb = song.rgAlbumGain,
            albumPeak = song.rgAlbumPeak,
            r128TrackGainDb = song.r128TrackGain,
            r128AlbumGainDb = song.r128AlbumGain,
            r128Enabled = settings.observeValue("audio.r128Support").first().toBooleanStrictOrNull() ?: true,
        )
        val preamp = ReplayGain.preampDb(
            hasData = rg.hasData,
            rgPreampDb = settings.observeValue("audio.rgPreampDb").first().toFloatOrNull() ?: 0f,
            noRgPreampDb = settings.observeValue("audio.noRgPreampDb").first().toFloatOrNull() ?: 0f,
        )
        val bitDepthRaw = settings.observeValue("audio.bitDepth").first()
        val outputBits = when (bitDepthRaw) {
            "16" -> 16
            "24" -> 24
            "32f" -> 32
            else -> 0
        }
        val config = DspConfig(
            trimDb = 0f, // per-song practice trim lands with M3
            rgGainDb = rg.gainDb,
            rgPeak = rg.peak?.takeIf { it > 0f } ?: 1f,
            rgPreampDb = preamp,
            clipProtection = settings.observeValue("audio.clipProtection").first().toBooleanStrictOrNull() ?: true,
            eqEnabled = settings.observeValue("eq.enabled").first().toBooleanStrictOrNull() ?: false,
            eqPreampDb = 0f,
            eqBands = emptyList(), // band editor / .wseq import push bands later
            limiterOn = settings.observeValue("audio.limiter").first().toBooleanStrictOrNull() ?: true,
            limiterCeilingDb = settings.observeValue("audio.limiterCeilingDb").first().toFloatOrNull() ?: -0.5f,
            ditherOn = settings.observeValue("audio.dither").first().toBooleanStrictOrNull() ?: true,
            outputBitDepth = outputBits,
            masterVolume = 1f,
            sampleRate = song.sampleRate?.takeIf { it > 0 } ?: 48000,
        )
        audioEngine.configureDsp(config)
    }

    private suspend fun ensurePrepared() {
        val sessionNow = session.value
        val entry = sessionNow.currentEntry ?: return
        val prepared = audioEngine.state.value.preparedUri
        if (prepared != entry.song.docUri) {
            prepareEntry(entry, sessionNow.positionMs)
        }
    }

    private suspend fun persistPositionNow() {
        val currentId = queueRepository.observePlaybackState().first().currentQueueItemId ?: return
        val positionMs = audioEngine.state.value.positionMs
        lastPersistedPositionMs = positionMs
        queueRepository.setCurrentItem(currentId, positionMs)
    }

    private companion object {
        const val RESTART_THRESHOLD_MS = 3_000L
        const val POSITION_PERSIST_QUANTUM_MS = 2_000L
    }
}

data class PlaybackSession(
    val currentEntry: QueueEntry? = null,
    val queue: List<QueueEntry> = emptyList(),
    val playbackState: PlaybackState = PlaybackState(),
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playWhenReady: Boolean = false,
) {
    val currentSong: Song? get() = currentEntry?.song
}
