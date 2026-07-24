package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.PlayWindow
import dev.trackforge.player.core.common.PlayWindowResolver
import dev.trackforge.player.core.common.SilenceMeasure
import dev.trackforge.player.core.common.TransitionPolicy
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.data.output.AudioRouteMonitor
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.data.output.PlaybackDspBuilder
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.VariantType
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max

/**
 * Live transport session over the explicit queue (§9).
 *
 * Gapless / crossfade: pre-opens the next queue item ~10 s early, arms a native
 * dual-lane transition (equal-power crossfade or hard cut), then adopts the new
 * queue row without a full re-prepare when the engine promotes the next lane.
 *
 * Play windows map cue children + silence skip into absolute file times while the
 * session surface uses display-relative positions (0…region length).
 */
@Singleton
class PlaybackController @Inject constructor(
    private val queueRepository: QueueRepository,
    private val libraryRepository: LibraryRepository,
    private val audioEngine: AudioEngine,
    private val settings: SettingsRepository,
    private val dspBuilder: PlaybackDspBuilder,
    private val profileStore: OutputProfileStore,
    private val routeMonitor: AudioRouteMonitor,
    private val silenceScanner: SilenceScanner,
    private val practiceRepository: PracticeRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val playWhenReady = MutableStateFlow(false)
    private var lastPersistedPositionMs: Long = -1L
    /** URI we last asked the engine to pre-open (avoid thrashing prepareNext). */
    private var prefetchedNextUri: String? = null
    /** When true, the currentId collector must not re-prepare (gapless adopt). */
    private var suppressPrepareForUri: String? = null

    /** Absolute play region for the prepared primary track. */
    private var activeWindow: PlayWindow = PlayWindow.full(0)
    /** Window used when pre-opening the next lane (promoted into [activeWindow] on adopt). */
    private var nextWindow: PlayWindow? = null

    val session: StateFlow<PlaybackSession> = combine(
        queueRepository.observeQueueWithSongs(),
        queueRepository.observePlaybackState(),
        audioEngine.state,
        playWhenReady,
    ) { entries, playbackState, engine, whenReady ->
        val current = entries.firstOrNull { it.queueItem.id == playbackState.currentQueueItemId }
        val displayPos = if (engine.preparedUri != null) {
            activeWindow.toDisplay(engine.positionMs)
        } else {
            playbackState.positionMs
        }
        val displayDur = when {
            activeWindow.displayDurationMs > 0 && engine.preparedUri != null ->
                activeWindow.displayDurationMs
            current?.song != null -> {
                val s = current.song
                val cueLen = if (s.cueStartMs != null && s.cueEndMs != null) {
                    (s.cueEndMs!! - s.cueStartMs!!).coerceAtLeast(0L)
                } else {
                    null
                }
                cueLen?.takeIf { it > 0 } ?: s.durationMs.takeIf { it > 0 } ?: engine.durationMs
            }
            else -> engine.durationMs
        }
        PlaybackSession(
            currentEntry = current,
            queue = entries,
            playbackState = playbackState,
            isPlaying = engine.isPlaying,
            positionMs = displayPos,
            durationMs = displayDur,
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
                        activeWindow = PlayWindow.full(0)
                        nextWindow = null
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
                        nextWindow?.let {
                            activeWindow = it
                            nextWindow = null
                        }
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

        // Prefetch + arm transition as we approach the end (engine absolute times).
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
                .collect { (absolutePos, isPlaying) ->
                    if (!isPlaying) return@collect
                    val displayPos = activeWindow.toDisplay(absolutePos)
                    if (lastPersistedPositionMs >= 0 &&
                        abs(displayPos - lastPersistedPositionMs) < POSITION_PERSIST_QUANTUM_MS
                    ) {
                        return@collect
                    }
                    val currentId = queueRepository.observePlaybackState().first().currentQueueItemId
                        ?: return@collect
                    lastPersistedPositionMs = displayPos
                    queueRepository.setCurrentItem(currentId, displayPos)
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
                seekTo(0L)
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
        val absolute = activeWindow.toAbsolute(positionMs)
        audioEngine.seekTo(absolute)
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
            val displayPos = activeWindow.toDisplay(audioEngine.state.value.positionMs)
            if (displayPos > RESTART_THRESHOLD_MS) {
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
            activeWindow = PlayWindow.full(0)
            nextWindow = null
        }
    }

    /**
     * Practice suite: set pitch-locked tempo (25…200%) and re-apply DSP stretch.
     */
    fun setPracticeSpeed(songId: Long, speedPct: Int) {
        scope.launch {
            practiceRepository.setSpeed(songId, speedPct)
            reapplyDspIfCurrent(songId)
        }
    }

    fun setPracticePitch(songId: Long, semitones: Int, cents: Int = 0) {
        scope.launch {
            practiceRepository.setPitch(songId, semitones, cents)
            reapplyDspIfCurrent(songId)
        }
    }

    fun setPracticeFormant(songId: Long, preserve: Boolean) {
        scope.launch {
            practiceRepository.setFormantPreserve(songId, preserve)
            reapplyDspIfCurrent(songId)
        }
    }

    fun setVariantMode(mode: dev.trackforge.player.core.model.VariantMode) {
        scope.launch {
            queueRepository.setVariantMode(mode)
            // Re-prepare the current song with the new variant URI at the same position.
            val current = session.value.currentEntry ?: return@launch
            prepareEntry(current, session.value.positionMs)
            if (playWhenReady.value) {
                audioEngine.play()
            }
        }
    }

    private suspend fun reapplyDspIfCurrent(songId: Long) {
        val song = session.value.currentEntry?.song ?: return
        if (song.id != songId) return
        applyDspForSong(song)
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
            seekTo(0L)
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
                seekTo(0L)
                if (playWhenReady.value) audioEngine.play()
            }
            RepeatMode.OFF, RepeatMode.QUEUE -> {
                val entries = queueRepository.observeQueueWithSongs().first()
                val index = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
                val hasNext = index >= 0 && index + 1 < entries.size
                when {
                    hasNext -> {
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

        val variantUri = resolveVariantUri(next.song, state.variantMode)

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
        if (!policy.gapless && xf <= 0L) return

        val lead = TransitionPolicy.prepareLeadMs(xf)
        if (remaining <= lead && prefetchedNextUri != variantUri) {
            prefetchedNextUri = variantUri
            try {
                val resolved = resolvePlayWindow(next.song, displayStartMs = 0L, overrideUri = variantUri)
                nextWindow = resolved.window
                audioEngine.prepareNext(
                    variantUri,
                    resolved.window.endMs,
                    resolved.absoluteStartMs,
                )
            } catch (t: Throwable) {
                Timber.e(t, "prepareNext failed")
                prefetchedNextUri = null
                nextWindow = null
            }
        }

        val eng = audioEngine.state.value
        if (xf > 0L &&
            remaining <= xf &&
            eng.hasNextPrepared &&
            eng.nextUri == variantUri &&
            !eng.transitionComplete
        ) {
            applyDspForSong(next.song)
            audioEngine.beginTransition(xf)
            suppressPrepareForUri = variantUri
            queueRepository.setCurrentItem(next.queueItem.id, positionMs = 0L)
        }
    }

    private suspend fun adoptTransitionedTrack(kind: TransitionPolicy.Kind) {
        val eng = audioEngine.state.value
        if (!eng.transitionComplete) return
        val uri = eng.preparedUri ?: return
        val entries = queueRepository.observeQueueWithSongs().first()
        // Match by docUri (which might be the variant URI)
        val entry = entries.firstOrNull { 
            val state = queueRepository.observePlaybackState().first()
            resolveVariantUri(it.song, state.variantMode) == uri 
        } ?: return
        suppressPrepareForUri = uri
        nextWindow?.let {
            activeWindow = it
            nextWindow = null
        }
        val state = queueRepository.observePlaybackState().first()
        if (state.currentQueueItemId != entry.queueItem.id) {
            val display = activeWindow.toDisplay(eng.positionMs)
            queueRepository.setCurrentItem(entry.queueItem.id, positionMs = display)
        }
        audioEngine.clearTransitionComplete()
        prefetchedNextUri = null
        Timber.d("Adopted transitioned track kind=%s uri=%s", kind, uri)
    }

    private suspend fun prepareEntry(entry: QueueEntry, displayStartMs: Long) {
        val song = entry.song
        if (song.missing) {
            Timber.w("Skipping missing song id=%s uri=%s", song.id, song.docUri)
            return
        }
        
        val mode = queueRepository.observePlaybackState().first().variantMode
        val variantUri = resolveVariantUri(song, mode)

        val resolved = resolvePlayWindow(song, displayStartMs, overrideUri = variantUri)
        // Already playing this URI after gapless promote.
        if (audioEngine.state.value.preparedUri == variantUri &&
            abs(audioEngine.state.value.positionMs - resolved.absoluteStartMs) <= 500
        ) {
            activeWindow = resolved.window
            return
        }
        lastPersistedPositionMs = -1L
        prefetchedNextUri = null
        nextWindow = null
        applyDspForSong(song)
        activeWindow = resolved.window
        // Engine duration = absolute EOS; start = absolute seek (cue + silence + resume).
        audioEngine.prepare(variantUri, resolved.window.endMs, resolved.absoluteStartMs)
        Timber.d(
            "Prepared window uri=%s absStart=%d absEnd=%d displayDur=%d",
            variantUri,
            resolved.absoluteStartMs,
            resolved.window.endMs,
            resolved.window.displayDurationMs,
        )
    }

    private suspend fun resolveVariantUri(song: Song, mode: dev.trackforge.player.core.model.VariantMode): String {
        return when (mode) {
            dev.trackforge.player.core.model.VariantMode.MAIN -> song.docUri
            dev.trackforge.player.core.model.VariantMode.INST -> {
                libraryRepository.observeVariants(song.id).first()
                    .firstOrNull { it.type == VariantType.INSTRUMENTAL }?.docUri ?: song.docUri
            }
            dev.trackforge.player.core.model.VariantMode.STEMS -> song.docUri // Fallback for now
        }
    }

    private suspend fun resolvePlayWindow(
        song: Song, 
        displayStartMs: Long,
        overrideUri: String? = null
    ): PlayWindowResolver.Result {
        val silenceOn = settings.observeValue("playback.silenceSkip").first()
            .toBooleanStrictOrNull() ?: false
        val thresholdDb = settings.observeValue("playback.silenceThresholdDb").first()
            .toFloatOrNull() ?: -60f
        val maxTrimSec = settings.observeValue("playback.silenceMaxTrimSec").first()
            .toIntOrNull() ?: 5
        val maxTrimMs = maxTrimSec.coerceIn(0, 30) * 1000L

        val regionStart = song.cueStartMs?.coerceAtLeast(0L) ?: 0L
        val regionEnd = when {
            song.cueEndMs != null && song.cueEndMs!! > regionStart -> song.cueEndMs!!
            song.cueStartMs != null -> regionStart + song.durationMs.coerceAtLeast(0L)
            else -> song.durationMs.coerceAtLeast(0L)
        }
        val fileDuration = max(regionEnd, song.durationMs)

        val uriForSilence = (overrideUri ?: song.docUri).substringBefore('#')
        val measured: SilenceMeasure? = if (silenceOn && maxTrimMs > 0) {
            silenceScanner.measure(
                uri = uriForSilence,
                regionStartMs = regionStart,
                regionEndMs = regionEnd,
                thresholdDb = thresholdDb,
                maxTrimMs = maxTrimMs,
            )
        } else {
            null
        }

        return PlayWindowResolver.resolve(
            PlayWindowResolver.Input(
                fileDurationMs = fileDuration,
                cueStartMs = song.cueStartMs,
                cueEndMs = song.cueEndMs ?: if (song.cueStartMs != null) regionEnd else null,
                silenceSkip = silenceOn,
                maxTrimMsPerEnd = maxTrimMs,
                measured = measured,
                displayStartMs = displayStartMs,
            ),
        )
    }

    private suspend fun applyDspForSong(song: Song) {
        val profile = try {
            profileStore.resolve(routeMonitor.deviceKey.value)
        } catch (_: Throwable) {
            null
        }
        val practice = try {
            practiceRepository.observeState(song.id).first()
        } catch (_: Throwable) {
            null
        }
        audioEngine.configureDsp(dspBuilder.build(song, profile, practice))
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
        val displayPos = activeWindow.toDisplay(audioEngine.state.value.positionMs)
        lastPersistedPositionMs = displayPos
        queueRepository.setCurrentItem(currentId, displayPos)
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
