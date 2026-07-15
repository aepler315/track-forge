package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.ReplayGain
import dev.trackforge.player.core.common.TransitionPolicy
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
 * Live transport session over the explicit queue (§9).
 *
 * Gapless / crossfade: pre-opens the next queue item ~10 s early, arms a native
 * dual-lane transition (equal-power crossfade or hard cut), then adopts the new
 * queue row without a full re-prepare when the engine promotes the next lane.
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
    /** URI we last asked the engine to pre-open (avoid thrashing prepareNext). */
    private var prefetchedNextUri: String? = null
    /** When true, the currentId collector must not re-prepare (gapless adopt). */
    private var suppressPrepareForUri: String? = null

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
        scope.launch {
            queueRepository.observePlaybackState()
                .map { it.currentQueueItemId }
                .distinctUntilChanged()
                .collect { currentId ->
                    if (currentId == null) {
                        audioEngine.release()
                        prefetchedNextUri = null
                        return@collect
                    }
                    val entry = queueRepository.observeQueueWithSongs().first()
                        .firstOrNull { it.queueItem.id == currentId }
                    if (entry == null) {
                        audioEngine.release()
                        return@collect
                    }
                    // Gapless/crossfade already promoted this URI in the engine.
                    if (suppressPrepareForUri == entry.song.docUri ||
                        audioEngine.state.value.preparedUri == entry.song.docUri
                    ) {
                        suppressPrepareForUri = null
                        if (playWhenReady.value && !audioEngine.state.value.isPlaying) {
                            audioEngine.play()
                        }
                        return@collect
                    }
                    val savedPosition = queueRepository.observePlaybackState().first().positionMs
                    prepareEntry(entry, savedPosition)
                    if (playWhenReady.value) {
                        audioEngine.play()
                    }
                }
        }

        // Natural end → advance (or engine already transitioned).
        scope.launch {
            audioEngine.state
                .map { it.ended to it.transitionComplete }
                .distinctUntilChanged()
                .collect { (ended, transitionComplete) ->
                    if (transitionComplete) {
                        adoptTransitionedTrack(TransitionPolicy.Kind.NaturalEnd)
                    } else if (ended) {
                        onTrackEnded()
                    }
                }
        }

        // Prefetch + arm transition as we approach the end.
        scope.launch {
            audioEngine.state
                .map { Triple(it.positionMs, it.durationMs, it.isPlaying) }
                .distinctUntilChanged()
                .collect { (positionMs, durationMs, isPlaying) ->
                    if (!isPlaying || durationMs <= 0) return@collect
                    maybePrefetchAndArm(positionMs, durationMs)
                }
        }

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

    fun playSong(songId: Long) {
        scope.launch {
            playWhenReady.value = true
            prefetchedNextUri = null
            audioEngine.cancelNext()
            queueRepository.playNow(songId)
        }
    }

    fun playQueueItem(queueItemId: Long) {
        scope.launch {
            playWhenReady.value = true
            val state = queueRepository.observePlaybackState().first()
            if (state.currentQueueItemId == queueItemId) {
                audioEngine.seekTo(0L)
                audioEngine.play()
            } else {
                prefetchedNextUri = null
                audioEngine.cancelNext()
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
        prefetchedNextUri = null
        audioEngine.cancelNext()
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
            jumpToIndex(entries, nextIndex, TransitionPolicy.Kind.Manual)
        }
    }

    fun skipToPrevious() {
        scope.launch {
            val enginePos = audioEngine.state.value.positionMs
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
            // Previous always hard-cuts (no prepared previous lane).
            jumpToIndex(entries, prevIndex, TransitionPolicy.Kind.Manual, forceHardCut = true)
        }
    }

    fun stop() {
        playWhenReady.value = false
        audioEngine.pause()
        scope.launch {
            persistPositionNow()
            prefetchedNextUri = null
            audioEngine.release()
        }
    }

    private suspend fun jumpToIndex(
        entries: List<QueueEntry>,
        index: Int,
        kind: TransitionPolicy.Kind,
        forceHardCut: Boolean = false,
    ) {
        playWhenReady.value = true
        val target = entries[index]
        val state = queueRepository.observePlaybackState().first()
        if (state.currentQueueItemId == target.queueItem.id) {
            queueRepository.setCurrentItem(target.queueItem.id, positionMs = 0L)
            audioEngine.seekTo(0L)
            audioEngine.play()
            return
        }

        val current = entries.firstOrNull { it.queueItem.id == state.currentQueueItemId }
        val engine = audioEngine.state.value
        val canSeamless = !forceHardCut &&
            engine.hasNextPrepared &&
            engine.nextUri == target.song.docUri

        if (canSeamless && current != null) {
            val policy = loadTransitionSettings()
            val xf = TransitionPolicy.crossfadeMs(
                kind = kind,
                settings = policy,
                currentIsCueChild = current.song.isCueChild,
                nextIsCueChild = target.song.isCueChild,
                sameAlbumContinuation = TransitionPolicy.sameAlbumContinuation(
                    current.song.album,
                    target.song.album,
                ),
            )
            applyDspForSong(target.song)
            audioEngine.beginTransition(xf)
            suppressPrepareForUri = target.song.docUri
            queueRepository.setCurrentItem(target.queueItem.id, positionMs = 0L)
            // If transition completes synchronously (simulated), adopt latch.
            if (audioEngine.state.value.transitionComplete) {
                adoptTransitionedTrack(kind)
            }
            return
        }

        prefetchedNextUri = null
        audioEngine.cancelNext()
        queueRepository.setCurrentItem(target.queueItem.id, positionMs = 0L)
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
                    hasNext -> {
                        // Prefer seamless natural transition if next was pre-opened.
                        val next = entries[index + 1]
                        val eng = audioEngine.state.value
                        if (eng.hasNextPrepared && eng.nextUri == next.song.docUri) {
                            val current = entries[index]
                            val policy = loadTransitionSettings()
                            val xf = TransitionPolicy.crossfadeMs(
                                kind = TransitionPolicy.Kind.NaturalEnd,
                                settings = policy,
                                currentIsCueChild = current.song.isCueChild,
                                nextIsCueChild = next.song.isCueChild,
                                sameAlbumContinuation = TransitionPolicy.sameAlbumContinuation(
                                    current.song.album,
                                    next.song.album,
                                ),
                            )
                            applyDspForSong(next.song)
                            audioEngine.beginTransition(xf)
                            suppressPrepareForUri = next.song.docUri
                            queueRepository.setCurrentItem(next.queueItem.id, positionMs = 0L)
                        } else {
                            skipToNext()
                        }
                    }
                    state.repeatMode == RepeatMode.QUEUE && entries.isNotEmpty() -> skipToNext()
                    else -> {
                        playWhenReady.value = false
                        persistPositionNow()
                    }
                }
            }
        }
    }

    private suspend fun maybePrefetchAndArm(positionMs: Long, durationMs: Long) {
        val remaining = durationMs - positionMs
        if (remaining < 0) return
        val entries = queueRepository.observeQueueWithSongs().first()
        val state = queueRepository.observePlaybackState().first()
        val index = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
        if (index < 0) return
        val current = entries[index]
        val next = when {
            index + 1 < entries.size -> entries[index + 1]
            state.repeatMode == RepeatMode.QUEUE && entries.isNotEmpty() -> entries[0]
            else -> return
        }
        if (next.song.missing || next.song.docUri == current.song.docUri) return

        val policy = loadTransitionSettings()
        val xf = TransitionPolicy.crossfadeMs(
            kind = TransitionPolicy.Kind.NaturalEnd,
            settings = policy,
            currentIsCueChild = current.song.isCueChild,
            nextIsCueChild = next.song.isCueChild,
            sameAlbumContinuation = TransitionPolicy.sameAlbumContinuation(
                current.song.album,
                next.song.album,
            ),
        )
        // Only pre-open when gapless is on or a crossfade is configured.
        if (!policy.gapless && xf <= 0L) return

        val lead = TransitionPolicy.prepareLeadMs(xf)
        if (remaining <= lead && prefetchedNextUri != next.song.docUri) {
            prefetchedNextUri = next.song.docUri
            try {
                audioEngine.prepareNext(next.song.docUri, next.song.durationMs, 0L)
            } catch (t: Throwable) {
                Timber.e(t, "prepareNext failed")
                prefetchedNextUri = null
            }
        }

        // Arm equal-power crossfade when we enter the fade window (xf > 0).
        // Gapless (xf == 0) is armed at natural end via onTrackEnded / beginTransition(0).
        val eng = audioEngine.state.value
        if (xf > 0L &&
            remaining <= xf &&
            eng.hasNextPrepared &&
            eng.nextUri == next.song.docUri &&
            !eng.transitionComplete
        ) {
            applyDspForSong(next.song)
            audioEngine.beginTransition(xf)
            suppressPrepareForUri = next.song.docUri
            queueRepository.setCurrentItem(next.queueItem.id, positionMs = 0L)
        }
    }

    private suspend fun adoptTransitionedTrack(kind: TransitionPolicy.Kind) {
        val eng = audioEngine.state.value
        if (!eng.transitionComplete) return
        val uri = eng.preparedUri ?: return
        val entries = queueRepository.observeQueueWithSongs().first()
        val entry = entries.firstOrNull { it.song.docUri == uri } ?: return
        suppressPrepareForUri = uri
        val state = queueRepository.observePlaybackState().first()
        if (state.currentQueueItemId != entry.queueItem.id) {
            queueRepository.setCurrentItem(entry.queueItem.id, positionMs = eng.positionMs)
        }
        audioEngine.clearTransitionComplete()
        prefetchedNextUri = null
        Timber.d("Adopted transitioned track kind=%s uri=%s", kind, uri)
    }

    private suspend fun prepareEntry(entry: QueueEntry, startPositionMs: Long) {
        val song = entry.song
        if (song.missing) {
            Timber.w("Skipping missing song id=%s uri=%s", song.id, song.docUri)
            return
        }
        // Already playing this URI after gapless promote.
        if (audioEngine.state.value.preparedUri == song.docUri &&
            audioEngine.state.value.positionMs <= startPositionMs + 500
        ) {
            return
        }
        lastPersistedPositionMs = -1L
        prefetchedNextUri = null
        applyDspForSong(song)
        audioEngine.prepare(song.docUri, song.durationMs, startPositionMs)
    }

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
            trimDb = 0f,
            rgGainDb = rg.gainDb,
            rgPeak = rg.peak?.takeIf { it > 0f } ?: 1f,
            rgPreampDb = preamp,
            clipProtection = settings.observeValue("audio.clipProtection").first().toBooleanStrictOrNull() ?: true,
            eqEnabled = settings.observeValue("eq.enabled").first().toBooleanStrictOrNull() ?: false,
            eqPreampDb = 0f,
            eqBands = emptyList(),
            limiterOn = settings.observeValue("audio.limiter").first().toBooleanStrictOrNull() ?: true,
            limiterCeilingDb = settings.observeValue("audio.limiterCeilingDb").first().toFloatOrNull() ?: -0.5f,
            ditherOn = settings.observeValue("audio.dither").first().toBooleanStrictOrNull() ?: true,
            outputBitDepth = outputBits,
            masterVolume = 1f,
            sampleRate = song.sampleRate?.takeIf { it > 0 } ?: 48000,
        )
        audioEngine.configureDsp(config)
    }

    private suspend fun loadTransitionSettings(): TransitionPolicy.Settings =
        TransitionPolicy.Settings(
            gapless = settings.observeValue("playback.gapless").first().toBooleanStrictOrNull() ?: true,
            crossfadeManualSec = settings.observeValue("playback.crossfadeManualSec").first().toIntOrNull() ?: 0,
            crossfadeShuffleSec = settings.observeValue("playback.crossfadeShuffleSec").first().toIntOrNull() ?: 0,
            crossfadeNaturalSec = settings.observeValue("playback.crossfadeNaturalSec").first().toIntOrNull() ?: 0,
            skipCrossfadeOnGaplessAlbums =
                settings.observeValue("playback.skipCrossfadeGapless").first().toBooleanStrictOrNull() ?: true,
        )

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
