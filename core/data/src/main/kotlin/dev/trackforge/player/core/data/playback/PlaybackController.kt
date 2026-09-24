package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.LoopPlay
import dev.trackforge.player.core.common.Metronome
import dev.trackforge.player.core.common.PlayWindow
import dev.trackforge.player.core.common.PlayWindowResolver
import dev.trackforge.player.core.common.SilenceMeasure
import dev.trackforge.player.core.common.SpeedTrainer
import dev.trackforge.player.core.common.StemMix
import dev.trackforge.player.core.common.TapTempo
import dev.trackforge.player.core.common.TransitionPolicy
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PracticeMemory
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.data.output.AudioRouteMonitor
import dev.trackforge.player.core.data.stats.ListenEndReason
import dev.trackforge.player.core.data.stats.ListenRecorder
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.data.output.PlaybackDspBuilder
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemMixRule
import dev.trackforge.player.core.model.StemProfile
import dev.trackforge.player.core.model.VariantMode
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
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
    private val listenRecorder: ListenRecorder,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val playWhenReady = MutableStateFlow(false)
    /** §9: skip the first persisted-queue prepare when resume-on-launch is off. */
    private var holdPrepare = false
    private var lastPersistedPositionMs: Long = -1L
    /** URI we last asked the engine to pre-open (avoid thrashing prepareNext). */
    private var prefetchedNextUri: String? = null
    /** When true, the currentId collector must not re-prepare (gapless adopt). */
    private var suppressPrepareForUri: String? = null

    /** Absolute play region for the prepared primary track. */
    private var activeWindow: PlayWindow = PlayWindow.full(0)
    /** Window used when pre-opening the next lane (promoted into [activeWindow] on adopt). */
    private var nextWindow: PlayWindow? = null

    /** Stem lanes currently prepared, in engine order. Cleared on song change. */
    private var activeStems: List<Stem> = emptyList()
    private var mixSongId: Long? = null
    private var profileRules: Map<String, StemMixRule> = emptyMap()
    private var savedRules: Map<String, StemMixRule> = emptyMap()
    private var savedMasterDb: Float = 0f
    private var sessionTweaks: Map<String, StemMixRule> = emptyMap()
    private var sessionMasterDb: Float = 0f
    private var sessionMasterSet: Boolean = false
    private var cachedProfiles: List<StemProfile> = emptyList()
    private var activeProfileId: Long? = null
    private var enterStemsState: String = "saved_else_flat"
    private val _stemMix = MutableStateFlow(StemMixSnapshot())
    val stemMix: StateFlow<StemMixSnapshot> = _stemMix.asStateFlow()

    private var trainer = SpeedTrainer.State()
    private var trainerSongId: Long? = null
    private var activeLoop: PracticeLoop? = null
    private var wrappingLoop = false
    private var loopPlaysCompleted = 0
    private var loopExhausted = false
    private var lastLoopWrapCount = 0L
    private var currentLoops: List<PracticeLoop> = emptyList()
    private val _effectivePractice = MutableStateFlow<PracticeState?>(null)
    val effectivePractice: StateFlow<PracticeState?> = _effectivePractice.asStateFlow()
    private val _speedTrainer = MutableStateFlow(SpeedTrainerSnapshot())
    val speedTrainer: StateFlow<SpeedTrainerSnapshot> = _speedTrainer.asStateFlow()
    /** Latest engine transport failure (§3.4) — latched until the next successful prepare. */
    val engineError: StateFlow<EnginePlaybackError?> =
        audioEngine.state.map { it.error }.stateIn(scope, SharingStarted.Eagerly, null)
    private val tapWallMs = ArrayDeque<Long>()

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
            settings.observeValue(SettingsKeys.SPEED_TRAINER_DEFAULTS).collect { raw ->
                val defaults = SpeedTrainer.parseConfig(raw)
                _speedTrainer.value = _speedTrainer.value.copy(defaults = defaults)
            }
        }

        scope.launch {
            session.map { it.currentSong?.id }.distinctUntilChanged()
                .flatMapLatest { id ->
                    if (id == null) flowOf(emptyList()) else practiceRepository.observeLoops(id)
                }
                .collect { loops ->
                    currentLoops = loops
                    refreshActiveLoop()
                }
        }

        scope.launch {
            combine(
                settings.observeValue(SettingsKeys.ACTIVE_STEM_PROFILE_ID),
                settings.observeValue(SettingsKeys.ENTER_STEMS_STATE),
                libraryRepository.observeStemProfiles(),
            ) { id, enter, profiles -> Triple(id, enter, profiles) }
                .collect { (id, enter, profiles) ->
                    cachedProfiles = profiles
                    activeProfileId = id.toLongOrNull()
                    enterStemsState = enter.ifBlank { "saved_else_flat" }
                    val songId = mixSongId
                    if (songId != null) {
                        loadMixLayers(songId, keepTweaks = true)
                    }
                    pushStemGains()
                }
        }

        scope.launch {
            applyLaunchPolicy()
            queueRepository.observePlaybackState()
                .map { it.currentQueueItemId }
                .distinctUntilChanged()
                .collect { currentId ->
                    if (currentId == null) {
                        finishListen(ListenEndReason.STOP)
                        audioEngine.release()
                        prefetchedNextUri = null
                        activeWindow = PlayWindow.full(0)
                        nextWindow = null
                        clearStemSession()
                        return@collect
                    }
                    val entry = queueRepository.observeQueueWithSongs().first()
                        .firstOrNull { it.queueItem.id == currentId }
                    if (entry == null) {
                        audioEngine.release()
                        return@collect
                    }
                    if (holdPrepare && !playWhenReady.value) return@collect
                    holdPrepare = false
                    val mode = queueRepository.observePlaybackState().first().variantMode
                    val expectedUri = playbackIdentityUri(entry.song, mode)
                    // Gapless/crossfade already promoted this URI in the engine.
                    if (suppressPrepareForUri == expectedUri ||
                        audioEngine.state.value.preparedUri == expectedUri ||
                        audioEngine.state.value.preparedUri == entry.song.docUri
                    ) {
                        suppressPrepareForUri = null
                        nextWindow?.let {
                            activeWindow = it
                            nextWindow = null
                        }
                        beginListen(entry.song)
                        if (playWhenReady.value && !audioEngine.state.value.isPlaying) {
                            applyPracticeOverlay(entry.song, countIn = true)
                            audioEngine.play()
                        }
                        return@collect
                    }
                    val savedPosition = queueRepository.observePlaybackState().first().positionMs
                    prepareEntry(entry, savedPosition)
                    if (playWhenReady.value) {
                        applyPracticeOverlay(entry.song, countIn = true)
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
                .map { Triple(it.positionMs, it.isPlaying, it.loopWrapCount) }
                .distinctUntilChanged()
                .collect { (positionMs, isPlaying, _) ->
                    val durationMs = audioEngine.state.value.durationMs
                    if (!isPlaying || durationMs <= 0) return@collect
                    if (handleNativeLoopWraps()) return@collect
                    if (maybeWrapActiveLoop(positionMs)) return@collect
                    if (trainer.running || activeLoop != null) return@collect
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

    fun playSong(
        songId: Long,
        variantMode: VariantMode? = null,
        contextType: String = PlaybackContext.ALL_SONGS,
        contextId: String = "",
    ) {
        scope.launch {
            holdPrepare = false
            finishListen(ListenEndReason.SKIP)
            playWhenReady.value = true
            prefetchedNextUri = null
            audioEngine.cancelNext()
            if (variantMode != null) queueRepository.setVariantMode(variantMode)
            queueRepository.setContext(contextType, contextId)
            queueRepository.playNow(songId)
        }
    }

    /**
     * Replace the explicit queue with [songIds] and start the first (§9 / playlists).
     * [shuffle] applies [ShuffleOrder] using the settings shuffle mode. [honorShuffleExclusions]
     * is for global/auto-continue pools — explicit album/folder shuffle passes false.
     */
    fun playSongIds(
        songIds: List<Long>,
        shuffle: Boolean = false,
        honorShuffleExclusions: Boolean = false,
        contextType: String? = null,
        contextId: String? = null,
    ) {
        val ids = songIds.filter { it > 0L }
        if (ids.isEmpty()) return
        scope.launch {
            holdPrepare = false
            finishListen(ListenEndReason.SKIP)
            playWhenReady.value = true
            prefetchedNextUri = null
            audioEngine.cancelNext()
            val ordered = if (shuffle) {
                val mode = ShuffleOrder.parseMode(settings.observeValue(SettingsKeys.SHUFFLE_MODE).first())
                queueRepository.setShuffleMode(mode)
                shuffleIds(ids, honorShuffleExclusions, mode)
            } else {
                ids
            }
            if (ordered.isEmpty()) return@launch
            queueRepository.setContext(
                contextType ?: PlaybackContext.LIST,
                contextId ?: PlaybackContext.encodeList(ordered),
            )
            queueRepository.clear()
            ordered.forEach { queueRepository.addToQueue(it) }
            val first = queueRepository.observeQueue().first().firstOrNull() ?: return@launch
            queueRepository.setCurrentItem(first.id, 0L)
        }
    }

    fun toggleShuffle() {
        scope.launch {
            val state = queueRepository.observePlaybackState().first()
            if (state.shuffleMode == ShuffleMode.OFF) {
                val mode = ShuffleOrder.parseMode(settings.observeValue(SettingsKeys.SHUFFLE_MODE).first())
                queueRepository.setShuffleMode(mode)
            } else {
                queueRepository.setShuffleMode(ShuffleMode.OFF)
            }
        }
    }

    fun setShuffleMode(mode: ShuffleMode) {
        scope.launch {
            queueRepository.setShuffleMode(mode)
            if (mode != ShuffleMode.OFF) {
                settings.setValue(SettingsKeys.SHUFFLE_MODE, ShuffleOrder.encodeMode(mode))
            }
        }
    }

    fun cycleRepeat() {
        scope.launch {
            val mode = queueRepository.observePlaybackState().first().repeatMode
            val next = when (mode) {
                RepeatMode.OFF -> RepeatMode.QUEUE
                RepeatMode.QUEUE -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            queueRepository.setRepeatMode(next)
        }
    }

    fun playQueueItem(queueItemId: Long) {
        scope.launch {
            holdPrepare = false
            playWhenReady.value = true
            val state = queueRepository.observePlaybackState().first()
            if (state.currentQueueItemId == queueItemId) {
                seekTo(0L)
                audioEngine.play()
            } else {
                finishListen(ListenEndReason.SKIP)
                prefetchedNextUri = null
                audioEngine.cancelNext()
                queueRepository.setCurrentItem(queueItemId, positionMs = 0L)
            }
        }
    }

    fun play() {
        scope.launch {
            holdPrepare = false
            playWhenReady.value = true
            ensurePrepared()
            applyPracticeOverlay(session.value.currentSong, countIn = true)
            audioEngine.play()
        }
    }

    fun jumpBack() {
        scope.launch {
            val sec = settings.observeValue(SettingsKeys.JUMP_BACK_SEC).first().toIntOrNull() ?: 5
            val pos = session.value.positionMs
            seekTo((pos - sec.coerceIn(1, 60) * 1_000L).coerceAtLeast(0L))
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
            val wrapping = index >= 0 && index + 1 >= entries.size && state.repeatMode == RepeatMode.QUEUE
            if (wrapping &&
                state.shuffleMode != ShuffleMode.OFF &&
                settings.observeValue(SettingsKeys.RESHUFFLE_ON_WRAP).first() != "false"
            ) {
                finishListen(ListenEndReason.SKIP)
                val ids = entries.map { it.song.id }
                val ordered = shuffleIds(ids, honorShuffleExclusions = false, state.shuffleMode, recent = ids)
                if (ordered.isEmpty()) return@launch
                queueRepository.clear()
                ordered.forEach { queueRepository.addToQueue(it) }
                val first = queueRepository.observeQueue().first().firstOrNull() ?: return@launch
                queueRepository.setCurrentItem(first.id, 0L)
                return@launch
            }
            val nextIndex = when {
                index < 0 -> 0
                index + 1 < entries.size -> index + 1
                state.repeatMode == RepeatMode.QUEUE -> 0
                else -> {
                    val songId = entries.getOrNull(index)?.song?.id ?: return@launch
                    finishListen(ListenEndReason.SKIP)
                    tryAutoContinue(songId, TransitionPolicy.Kind.Manual)
                    return@launch
                }
            }
            finishListen(ListenEndReason.SKIP)
            jumpToIndex(entries, resolvePlayableIndex(entries, nextIndex), TransitionPolicy.Kind.Manual)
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
            finishListen(ListenEndReason.SKIP)
            jumpToIndex(entries, prevIndex, TransitionPolicy.Kind.Manual, forceHardCut = true)
        }
    }

    fun stop() {
        playWhenReady.value = false
        audioEngine.pause()
        scope.launch {
            finishListen(ListenEndReason.STOP)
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
            mutatePractice(songId) { it.copy(speedPct = speedPct.coerceIn(25, 200)) }
            reapplyDspIfCurrent(songId)
        }
    }

    fun setPracticePitch(songId: Long, semitones: Int, cents: Int = 0) {
        scope.launch {
            mutatePractice(songId) {
                it.copy(
                    pitchSemitones = semitones.coerceIn(-12, 12),
                    pitchCents = cents.coerceIn(-100, 100),
                )
            }
            reapplyDspIfCurrent(songId)
        }
    }

    fun setPracticeFormant(songId: Long, preserve: Boolean) {
        scope.launch {
            mutatePractice(songId) { it.copy(formantPreserve = preserve) }
            reapplyDspIfCurrent(songId)
        }
    }

    fun setPracticeTrim(songId: Long, trimDb: Float) {
        scope.launch {
            mutatePractice(songId) { it.copy(trimDb = trimDb.coerceIn(-15f, 15f)) }
            reapplyDspIfCurrent(songId)
        }
    }

    fun setPracticeChannelIso(songId: Long, channelIso: Int) {
        scope.launch {
            mutatePractice(songId) { it.copy(channelIso = channelIso.coerceIn(0, 2)) }
            applyPracticeOverlay(session.value.currentSong, countIn = false)
        }
    }

    fun setPracticeMetronome(songId: Long, on: Boolean) {
        scope.launch {
            mutatePractice(songId) { it.copy(metronomeOn = on) }
            applyPracticeOverlay(session.value.currentSong, countIn = false)
        }
    }

    fun setPracticeNotes(songId: Long, notes: String) {
        scope.launch { mutatePractice(songId) { it.copy(notes = notes) } }
    }

    fun setPracticeTimeSignature(songId: Long, numerator: Int, denominator: Int) {
        scope.launch {
            mutatePractice(songId) {
                it.copy(
                    timeSigNum = numerator.coerceIn(1, 16),
                    timeSigDen = denominator.coerceIn(1, 16),
                )
            }
            applyPracticeOverlay(session.value.currentSong, countIn = false)
        }
    }

    fun setPracticeActiveLoop(songId: Long, loopId: Long?) {
        scope.launch { mutatePractice(songId) { it.copy(activeLoopId = loopId) } }
    }

    fun clearPractice(songId: Long) {
        scope.launch {
            practiceRepository.clearSong(songId)
            libraryRepository.deleteMix(songId)
            _effectivePractice.value = PracticeMemory.defaults(songId, formantDefault())
            currentLoops = emptyList()
            activeLoop = null
            loopPlaysCompleted = 0
            loopExhausted = false
            if (mixSongId == songId) {
                loadMixLayers(songId, keepTweaks = false)
                pushStemGains()
            }
            reapplyDspIfCurrent(songId)
            applyPracticeOverlay(session.value.currentSong, countIn = false)
        }
    }

    fun tapTempo() {
        scope.launch {
            val song = session.value.currentSong ?: return@launch
            val now = System.currentTimeMillis()
            tapWallMs.addLast(now)
            while (tapWallMs.size > 8) tapWallMs.removeFirst()
            val intervals = tapWallMs.zipWithNext { a, b -> b - a }
            val practice = currentPractice(song.id)
            val result = TapTempo.fromTaps(
                intervals,
                lastSourceMs = session.value.positionMs,
                beatsPerBar = practice.timeSigNum.coerceAtLeast(1),
            ) ?: return@launch
            val save = settings.observeValue(SettingsKeys.TAP_TEMPO_SAVES_BPM).first()
                .toBooleanStrictOrNull() ?: true
            val next = practice.copy(bpm = result.bpm, downbeatOffsetMs = result.downbeatOffsetMs)
            _effectivePractice.value = next
            if (save && memoryOn()) persistEffective(next)
            applyPracticeOverlay(session.value.currentSong, countIn = false)
        }
    }

    /**
     * Start the speed trainer (§8.7 / §11) on the current song. Seeks to the active
     * loop start (or 0) and applies [SpeedTrainer.Config.startPct].
     */
    fun startSpeedTrainer(config: SpeedTrainer.Config? = null) {
        scope.launch {
            val song = session.value.currentSong ?: return@launch
            val cfg = (config ?: SpeedTrainer.parseConfig(
                settings.observeValue(SettingsKeys.SPEED_TRAINER_DEFAULTS).first(),
            )).clamp()
            trainer = SpeedTrainer.start(cfg)
            trainerSongId = song.id
            publishTrainer()
            mutatePractice(song.id) { it.copy(speedPct = trainer.currentPct) }
            reapplyDspIfCurrent(song.id)
            wrappingLoop = true
            seekTo(activeLoop?.startMs ?: 0L)
            wrappingLoop = false
            playWhenReady.value = true
            ensurePrepared()
            audioEngine.play()
        }
    }

    fun stopSpeedTrainer() {
        trainer = SpeedTrainer.stop(trainer)
        trainerSongId = null
        publishTrainer()
    }

    fun saveSpeedTrainerDefaults(config: SpeedTrainer.Config) {
        scope.launch {
            settings.setValue(SettingsKeys.SPEED_TRAINER_DEFAULTS, SpeedTrainer.encodeConfig(config))
        }
    }

    fun setVariantMode(mode: VariantMode) {
        scope.launch {
            val current = session.value.currentEntry ?: return@launch
            val previous = queueRepository.observePlaybackState().first().variantMode
            queueRepository.setVariantMode(mode)
            if (previous == mode) return@launch
            if (skipMissingVariantIfNeeded(current)) return@launch
            swapOrPrepareVariant(current, session.value.positionMs, mode)
        }
    }

    /** Notification / widget custom slot: Main → Inst → Stems, skipping missing variants. */
    fun cycleVariant() {
        scope.launch {
            val song = session.value.currentSong ?: return@launch
            val current = session.value.playbackState.variantMode
            val hasInst = libraryRepository.instrumentalUri(song.id) != null
            val hasStems = libraryRepository.stemsForSong(song.id).isNotEmpty()
            val next = VariantCycle.next(current, hasInst, hasStems)
            if (next != current) setVariantMode(next)
        }
    }

    /**
     * §8.4: open the target graph paused at the current source-time, equal-power
     * swap (default 30 ms, user 0–200), queue untouched. Paused sessions just
     * re-prepare at the saved position.
     */
    private suspend fun swapOrPrepareVariant(
        entry: QueueEntry,
        displayStartMs: Long,
        mode: VariantMode,
    ) {
        val song = entry.song
        val engine = audioEngine.state.value
        val playing = engine.isPlaying || playWhenReady.value
        val swapMs = settings.observeValue("variants.switchCrossfadeMs").first()
            .toIntOrNull()?.coerceIn(0, 200) ?: 30

        if (mixSongId != song.id) {
            clearStemSession()
            mixSongId = song.id
            loadMixLayers(song.id, keepTweaks = false)
        }

        val expected = playbackIdentityUri(song, mode)
        if (engine.preparedUri == expected) {
            if (mode == VariantMode.STEMS) {
                val stems = libraryRepository.stemsForSong(song.id)
                if (stems.isNotEmpty()) {
                    activeStems = stems
                    pushStemGains()
                }
            } else {
                activeStems = emptyList()
            }
            if (playWhenReady.value && !engine.isPlaying) audioEngine.play()
            return
        }

        // Drop a queued gapless prefetch — this is a same-song graph swap.
        prefetchedNextUri = null
        audioEngine.cancelNext()

        if (!playing) {
            prepareEntry(entry, displayStartMs)
            return
        }

        val swapped = if (mode == VariantMode.STEMS) {
            val stems = libraryRepository.stemsForSong(song.id)
            if (stems.isEmpty()) {
                swapToFile(song, expected, displayStartMs, swapMs)
            } else {
                swapToStems(song, stems, displayStartMs, swapMs)
            }
        } else {
            swapToFile(song, expected, displayStartMs, swapMs)
        }

        if (!swapped) {
            prepareEntry(entry, displayStartMs)
            if (playWhenReady.value) audioEngine.play()
        }
    }

    private suspend fun swapToFile(
        song: Song,
        uri: String,
        displayStartMs: Long,
        swapMs: Int,
    ): Boolean {
        val resolved = resolvePlayWindow(song, displayStartMs, overrideUri = uri)
        try {
            audioEngine.prepareNext(uri, resolved.window.endMs, resolved.absoluteStartMs)
        } catch (t: Throwable) {
            Timber.e(t, "variant swap prepareNext failed")
            return false
        }
        if (!audioEngine.state.value.hasNextPrepared) return false
        applyDspForSong(song)
        audioEngine.beginVariantSwap(swapMs.toLong())
        activeWindow = resolved.window
        activeStems = emptyList()
        if (playWhenReady.value && !audioEngine.state.value.isPlaying) {
            audioEngine.play()
        }
        return true
    }

    private suspend fun swapToStems(
        song: Song,
        stems: List<Stem>,
        displayStartMs: Long,
        swapMs: Int,
    ): Boolean {
        val maxDur = stems.maxOf { it.durationMs ?: 0L }.takeIf { it > 0 } ?: song.durationMs
        val window = PlayWindow.full(maxDur)
        val start = displayStartMs.coerceIn(0L, window.displayDurationMs)
        val identity = stemsIdentityUri(song.id)
        val opened = try {
            audioEngine.prepareIncomingStems(
                lanes = stems.map { StemLaneSpec(uri = it.docUri, durationMs = it.durationMs ?: maxDur) },
                durationMs = maxDur,
                startPositionMs = start,
                logicalUri = identity,
            )
        } catch (t: Throwable) {
            Timber.e(t, "variant swap prepareIncomingStems failed")
            false
        }
        if (!opened) return false
        applyDspForSong(song)
        activeStems = stems
        audioEngine.beginVariantSwap(swapMs.toLong())
        pushStemGains()
        activeWindow = window
        if (playWhenReady.value && !audioEngine.state.value.isPlaying) {
            audioEngine.play()
        }
        return true
    }

    /**
     * Live mixer tweak (§10 session layer). Applied immediately to prepared stem lanes;
     * discarded on song change unless saved.
     */
    fun updateStemMix(stemName: String, rule: StemMixRule) {
        sessionTweaks = sessionTweaks + (stemName to rule)
        pushStemGains()
    }

    fun setStemMasterDb(masterDb: Float) {
        sessionMasterDb = masterDb
        sessionMasterSet = true
        pushStemGains()
    }

    fun resetStemMix() {
        sessionTweaks = activeStems.associate { stem ->
            (stem.canonicalName ?: stem.rawName) to StemMixRule()
        }
        sessionMasterDb = 0f
        sessionMasterSet = true
        pushStemGains()
    }

    fun setActiveStemProfile(id: Long?) {
        scope.launch {
            sessionTweaks = emptyMap()
            sessionMasterSet = false
            sessionMasterDb = 0f
            settings.setValue(SettingsKeys.ACTIVE_STEM_PROFILE_ID, id?.toString().orEmpty())
        }
    }

    fun toggleFavorite(songId: Long, currentlyFavorite: Boolean) {
        scope.launch { libraryRepository.setFavorite(songId, !currentlyFavorite) }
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
        if (handlePracticeEnd()) return
        finishListen(ListenEndReason.NATURAL)
        val state = queueRepository.observePlaybackState().first()
        when (state.repeatMode) {
            RepeatMode.ONE -> {
                seekTo(0L)
                session.value.currentSong?.let { beginListen(it) }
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
                        val songId = entries.getOrNull(index)?.song?.id
                        if (songId == null || !tryAutoContinue(songId, TransitionPolicy.Kind.NaturalEnd)) {
                            playWhenReady.value = false
                            persistPositionNow()
                        }
                    }
                }
            }
        }
    }

    /**
     * Native/sim engine owns the sample-accurate wrap (§8.7). Each wrap bumps
     * [EnginePlaybackState.loopWrapCount]; we count trainer passes and finite
     * play-count here without seeking (the engine already jumped to A).
     */
    private fun handleNativeLoopWraps(): Boolean {
        val wraps = audioEngine.state.value.loopWrapCount
        if (wraps <= lastLoopWrapCount) return false
        val delta = (wraps - lastLoopWrapCount).toInt().coerceAtLeast(0)
        lastLoopWrapCount = wraps
        if (activeLoop == null && !trainer.running) return true
        repeat(delta) {
            onLoopPassCompleted(seek = false)
            if (loopExhausted) return@repeat
        }
        return true
    }

    private fun onLoopPassCompleted(seek: Boolean) {
        val loop = activeLoop
        loopPlaysCompleted += 1
        if (trainer.running) applyTrainerPass()
        val wrap = loop == null || LoopPlay.shouldWrap(loop.playCount, loopPlaysCompleted)
        if (wrap) {
            if (seek) {
                wrappingLoop = true
                seekTo(loop?.startMs ?: 0L)
                wrappingLoop = false
            }
        } else {
            loopExhausted = true
            loopPlaysCompleted = 0
            audioEngine.clearLoop()
            val songId = loop?.songId ?: session.value.currentSong?.id
            if (songId != null) {
                scope.launch { mutatePractice(songId) { it.copy(activeLoopId = null) } }
            }
        }
    }

    private fun maybeWrapActiveLoop(absolutePos: Long): Boolean {
        val loop = activeLoop ?: return false
        if (loop.endMs <= loop.startMs) return false
        if (wrappingLoop) return true
        val displayPos = activeWindow.toDisplay(absolutePos)
        if (displayPos < loop.endMs) return false
        if (loopExhausted) return true
        onLoopPassCompleted(seek = true)
        return true
    }

    private suspend fun handlePracticeEnd(): Boolean {
        if (!trainer.running && activeLoop == null) return false
        val loop = activeLoop
        if (loop != null) {
            if (loopExhausted) return false
            loopPlaysCompleted += 1
            if (trainer.running) applyTrainerPass()
            if (!LoopPlay.shouldWrap(loop.playCount, loopPlaysCompleted)) {
                loopExhausted = true
                loopPlaysCompleted = 0
                audioEngine.clearLoop()
                mutatePractice(loop.songId) { it.copy(activeLoopId = null) }
                return false
            }
        } else if (trainer.running) {
            applyTrainerPass()
        }
        wrappingLoop = true
        seekTo(loop?.startMs ?: 0L)
        wrappingLoop = false
        if (playWhenReady.value && (trainer.running || activeLoop != null)) {
            audioEngine.play()
        }
        return true
    }

    private fun applyTrainerPass() {
        val previous = trainer
        trainer = SpeedTrainer.onPass(trainer)
        publishTrainer()
        val songId = session.value.currentSong?.id ?: return
        if (trainer.currentPct != previous.currentPct) {
            scope.launch {
                mutatePractice(songId) { it.copy(speedPct = trainer.currentPct) }
                reapplyDspIfCurrent(songId)
            }
        }
        if (previous.running && !trainer.running) {
            playWhenReady.value = false
            audioEngine.pause()
        }
    }

    private fun publishTrainer() {
        _speedTrainer.value = _speedTrainer.value.copy(run = trainer)
    }

    private fun stopTrainerIfSongChanged(songId: Long) {
        if (trainer.running && trainerSongId != null && trainerSongId != songId) {
            trainer = SpeedTrainer.stop(trainer)
            trainerSongId = null
            publishTrainer()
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
        val nextCandidate = when {
            index + 1 < entries.size -> index + 1
            state.repeatMode == RepeatMode.QUEUE && entries.isNotEmpty() -> 0
            else -> return
        }
        val playable = resolvePlayableIndex(entries, nextCandidate)
        val next = entries[playable]
        if (next.song.missing || next.song.docUri == current.song.docUri) return

        // Stem sets are N-lane prepares; gapless dual-lane prefetch is single-file only.
        if (state.variantMode == VariantMode.STEMS) return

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
            finishListen(ListenEndReason.NATURAL)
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
        if (kind == TransitionPolicy.Kind.NaturalEnd) {
            finishListen(ListenEndReason.NATURAL)
        }
        beginListen(entry.song)
        Timber.d("Adopted transitioned track kind=%s uri=%s", kind, uri)
    }

    private suspend fun prepareEntry(entry: QueueEntry, displayStartMs: Long) {
        val song = entry.song
        stopTrainerIfSongChanged(song.id)
        if (song.missing) {
            Timber.w("Skipping missing song id=%s uri=%s", song.id, song.docUri)
            return
        }
        if (skipMissingVariantIfNeeded(entry)) return

        if (mixSongId != song.id) {
            clearStemSession()
            mixSongId = song.id
            loadMixLayers(song.id, keepTweaks = false)
        }
        loadPracticeSession(song.id)
        val startMs = resolveStartMs(song, displayStartMs)

        val mode = queueRepository.observePlaybackState().first().variantMode
        if (mode == VariantMode.STEMS) {
            val stems = libraryRepository.stemsForSong(song.id)
            if (stems.isNotEmpty()) {
                prepareStemSet(song, stems, startMs)
                return
            }
        }

        activeStems = emptyList()
        val variantUri = resolveVariantUri(song, mode)

        val resolved = resolvePlayWindow(song, startMs, overrideUri = variantUri)
        // Already playing this URI after gapless promote.
        if (audioEngine.state.value.preparedUri == variantUri &&
            abs(audioEngine.state.value.positionMs - resolved.absoluteStartMs) <= 500
        ) {
            activeWindow = resolved.window
            beginListen(song)
            return
        }
        lastPersistedPositionMs = -1L
        prefetchedNextUri = null
        nextWindow = null
        applyDspForSong(song)
        activeWindow = resolved.window
        // Engine duration = absolute EOS; start = absolute seek (cue + silence + resume).
        audioEngine.prepare(variantUri, resolved.window.endMs, resolved.absoluteStartMs)
        beginListen(song)
        Timber.d(
            "Prepared window uri=%s absStart=%d absEnd=%d displayDur=%d",
            variantUri,
            resolved.absoluteStartMs,
            resolved.window.endMs,
            resolved.window.displayDurationMs,
        )
    }

    private suspend fun prepareStemSet(song: Song, stems: List<Stem>, displayStartMs: Long) {
        activeStems = stems
        val identity = stemsIdentityUri(song.id)
        val maxDur = stems.maxOf { it.durationMs ?: 0L }.takeIf { it > 0 } ?: song.durationMs
        val window = PlayWindow.full(maxDur)
        val start = displayStartMs.coerceIn(0L, window.displayDurationMs)
        if (audioEngine.state.value.preparedUri == identity &&
            abs(audioEngine.state.value.positionMs - start) <= 500
        ) {
            activeWindow = window
            pushStemGains()
            beginListen(song)
            return
        }
        lastPersistedPositionMs = -1L
        prefetchedNextUri = null
        nextWindow = null
        applyDspForSong(song)
        activeWindow = window
        audioEngine.prepareStems(
            lanes = stems.map { StemLaneSpec(uri = it.docUri, durationMs = it.durationMs ?: maxDur) },
            durationMs = maxDur,
            startPositionMs = start,
            logicalUri = identity,
        )
        pushStemGains()
        beginListen(song)
        Timber.d(
            "Prepared %d stem lanes song=%s start=%d dur=%d",
            stems.size,
            song.id,
            start,
            maxDur,
        )
    }

    /** §10: auto-skip songs that lack the active variant; null playable → fall back to Main. */
    private suspend fun skipMissingVariantIfNeeded(entry: QueueEntry): Boolean {
        val entries = queueRepository.observeQueueWithSongs().first()
        val index = entries.indexOfFirst { it.queueItem.id == entry.queueItem.id }
        if (index < 0) return false
        val playable = resolvePlayableIndex(entries, index)
        if (playable == index) return false
        finishListen(ListenEndReason.SKIP)
        queueRepository.setCurrentItem(entries[playable].queueItem.id, 0L)
        return true
    }

    private suspend fun resolvePlayableIndex(entries: List<QueueEntry>, from: Int): Int {
        val state = queueRepository.observePlaybackState().first()
        val skip = MissingVariant.isSkip(
            settings.observeValue(SettingsKeys.MISSING_VARIANT_BEHAVIOR).first(),
        )
        if (!skip) return from
        val mode = state.variantMode
        val has = BooleanArray(entries.size)
        for (i in entries.indices) {
            val song = entries[i].song
            has[i] = when (mode) {
                VariantMode.MAIN -> true
                VariantMode.INST -> libraryRepository.instrumentalUri(song.id) != null
                VariantMode.STEMS -> libraryRepository.stemsForSong(song.id).isNotEmpty()
            }
        }
        return MissingVariant.playableIndex(
            size = entries.size,
            from = from,
            skip = true,
            hasVariantAt = { has[it] },
            repeatQueue = state.repeatMode == RepeatMode.QUEUE,
        ) ?: from
    }

    private suspend fun resolveVariantUri(song: Song, mode: VariantMode): String {
        return when (mode) {
            VariantMode.MAIN -> song.docUri
            VariantMode.INST -> libraryRepository.instrumentalUri(song.id) ?: song.docUri
            VariantMode.STEMS -> song.docUri
        }
    }

    private suspend fun playbackIdentityUri(song: Song, mode: VariantMode): String {
        return when (mode) {
            VariantMode.MAIN -> song.docUri
            VariantMode.INST -> libraryRepository.instrumentalUri(song.id) ?: song.docUri
            VariantMode.STEMS -> {
                val stems = libraryRepository.stemsForSong(song.id)
                if (stems.isEmpty()) song.docUri else stemsIdentityUri(song.id)
            }
        }
    }

    private fun pushStemGains() {
        val applySaved = enterStemsState != "always_flat"
        val resolved = StemMix.compose(
            profile = profileRules.toLanes(),
            saved = savedRules.toLanes(),
            applySaved = applySaved,
            tweaks = sessionTweaks.toLanes(),
        )
        val master = StemMix.composeMaster(
            savedMasterDb = savedMasterDb,
            applySaved = applySaved,
            sessionMasterDb = sessionMasterDb,
            sessionMasterSet = sessionMasterSet,
        )
        val profileApplied = activeProfileId != null && profileRules.isNotEmpty()
        _stemMix.value = StemMixSnapshot(
            rules = resolved.mapValues { (_, lane) ->
                StemMixRule(gainDb = lane.gainDb, mute = lane.mute, solo = lane.solo)
            },
            masterDb = master,
            activeProfileId = activeProfileId,
            profiles = cachedProfiles,
            altered = StemMix.isAltered(resolved, master, profileApplied),
        )
        if (activeStems.isEmpty()) return
        val lanes = activeStems.map { stem ->
            val name = stem.canonicalName ?: stem.rawName
            resolved[name] ?: StemMix.Lane()
        }
        audioEngine.setStemGains(StemMix.linearGains(lanes, master))
    }

    private fun clearStemSession() {
        activeStems = emptyList()
        sessionTweaks = emptyMap()
        sessionMasterDb = 0f
        sessionMasterSet = false
        savedRules = emptyMap()
        savedMasterDb = 0f
        profileRules = emptyMap()
        mixSongId = null
        pushStemGains()
    }

    private suspend fun loadMixLayers(songId: Long, keepTweaks: Boolean) {
        if (!keepTweaks) {
            sessionTweaks = emptyMap()
            sessionMasterSet = false
            sessionMasterDb = 0f
        }
        cachedProfiles = libraryRepository.observeStemProfiles().first()
        activeProfileId = settings.observeValue(SettingsKeys.ACTIVE_STEM_PROFILE_ID).first().toLongOrNull()
        enterStemsState = settings.observeValue(SettingsKeys.ENTER_STEMS_STATE).first()
            .ifBlank { "saved_else_flat" }
        val applySaved = enterStemsState != "always_flat"
        val saved = if (applySaved) libraryRepository.savedMixForSong(songId) else null
        savedRules = saved?.let { parseMixJson(it.mix) } ?: emptyMap()
        savedMasterDb = saved?.masterDb ?: 0f
        val profile = activeProfileId?.let { id -> cachedProfiles.firstOrNull { it.id == id } }
        profileRules = profile?.decodedRules() ?: emptyMap()
    }

    private fun parseMixJson(raw: String): Map<String, StemMixRule> = try {
        Json.decodeFromString(raw)
    } catch (_: Exception) {
        emptyMap()
    }

    private fun Map<String, StemMixRule>.toLanes(): Map<String, StemMix.Lane> =
        mapValues { (_, rule) -> StemMix.Lane(gainDb = rule.gainDb, mute = rule.mute, solo = rule.solo) }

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

    private suspend fun applyPracticeOverlay(target: Song?, countIn: Boolean) {
        val song = target ?: session.value.currentSong ?: return
        val st = currentPractice(song.id)
        val bars = if (countIn) {
            val pos = session.value.positionMs
            val nearStart = pos <= 200L
            val loopStart = activeLoop?.startMs
            val nearLoop = loopStart != null && abs(pos - loopStart) <= 200L
            if (nearStart || nearLoop) {
                settings.observeValue(SettingsKeys.COUNT_IN_BARS).first().toIntOrNull() ?: 1
            } else {
                0
            }
        } else {
            0
        }
        val vol = (settings.observeValue(SettingsKeys.METRONOME_VOLUME).first().toIntOrNull() ?: 80) / 100f
        val grid = Metronome.grid(
            bpm = if (st.bpm > 1f) st.bpm else Metronome.DEFAULT_BPM,
            beatsPerBar = st.timeSigNum,
            downbeatOffsetMs = st.downbeatOffsetMs,
        )
        val beats = grid.countInBeats(bars)
        audioEngine.setPracticeOverlay(
            channelIso = st.channelIso,
            metronomeOn = st.metronomeOn || beats > 0,
            bpm = grid.bpm,
            timeSigNum = st.timeSigNum,
            timeSigDen = st.timeSigDen,
            downbeatOffsetMs = st.downbeatOffsetMs,
            metronomeGain = vol,
            countInBeats = beats,
        )
    }

    private suspend fun applyDspForSong(song: Song) {
        val profile = try {
            profileStore.resolve(routeMonitor.deviceKey.value)
        } catch (_: Throwable) {
            null
        }
        val practice = _effectivePractice.value?.takeIf { it.songId == song.id }
            ?: currentPractice(song.id)
        audioEngine.configureDsp(dspBuilder.build(song, profile, practice))
    }

    private suspend fun memoryOn(): Boolean =
        PracticeMemory.isOn(settings.observeValue(SettingsKeys.PRACTICE_MEMORY).first())

    private suspend fun formantDefault(): Boolean =
        settings.observeValue(SettingsKeys.FORMANT_PRESERVE).first().toBooleanStrictOrNull() ?: true

    private suspend fun currentPractice(songId: Long): PracticeState {
        val sessionState = _effectivePractice.value?.takeIf { it.songId == songId }
        if (sessionState != null) return sessionState
        val stored = try {
            practiceRepository.observeState(songId).first()
        } catch (_: Throwable) {
            PracticeMemory.defaults(songId, formantDefault())
        }
        return PracticeMemory.effective(stored, memoryOn(), formantDefault())
    }

    private suspend fun loadPracticeSession(songId: Long) {
        val stored = try {
            practiceRepository.observeState(songId).first()
        } catch (_: Throwable) {
            PracticeMemory.defaults(songId, formantDefault())
        }
        _effectivePractice.value = PracticeMemory.effective(stored, memoryOn(), formantDefault())
        currentLoops = try {
            practiceRepository.observeLoops(songId).first()
        } catch (_: Throwable) {
            emptyList()
        }
        refreshActiveLoop()
    }

    private suspend fun mutatePractice(songId: Long, transform: (PracticeState) -> PracticeState) {
        val next = transform(currentPractice(songId))
        _effectivePractice.value = next
        refreshActiveLoop()
        if (memoryOn()) persistEffective(next)
    }

    private suspend fun persistEffective(state: PracticeState) {
        val lastPos = try {
            practiceRepository.observeState(state.songId).first().lastPositionMs
        } catch (_: Throwable) {
            state.lastPositionMs
        }
        practiceRepository.upsertState(state.copy(lastPositionMs = lastPos))
    }

    private fun refreshActiveLoop() {
        val id = _effectivePractice.value?.activeLoopId
        val next = currentLoops.firstOrNull { it.id == id }
        val boundsChanged = activeLoop?.id != next?.id ||
            activeLoop?.startMs != next?.startMs ||
            activeLoop?.endMs != next?.endMs
        if (activeLoop?.id != next?.id) {
            loopPlaysCompleted = 0
            loopExhausted = false
            lastLoopWrapCount = audioEngine.state.value.loopWrapCount
        }
        activeLoop = next
        if (boundsChanged) pushLoopToEngine()
    }

    private fun pushLoopToEngine() {
        val loop = activeLoop
        if (loop != null && !loopExhausted && loop.endMs > loop.startMs) {
            audioEngine.setLoop(
                activeWindow.toAbsolute(loop.startMs),
                activeWindow.toAbsolute(loop.endMs),
            )
        } else {
            audioEngine.clearLoop()
        }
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
        val mode = sessionNow.playbackState.variantMode
        val expected = playbackIdentityUri(entry.song, mode)
        if (prepared != expected && prepared != entry.song.docUri) {
            prepareEntry(entry, sessionNow.positionMs)
        }
    }

    /** §9: when the explicit queue drains, play the next song in the stored context. */
    private suspend fun tryAutoContinue(currentSongId: Long, kind: TransitionPolicy.Kind): Boolean {
        if (!PlaybackContext.isOn(settings.observeValue(SettingsKeys.AUTO_CONTINUE).first())) return false
        val state = queueRepository.observePlaybackState().first()
        val type = state.contextType ?: return false
        val songs = libraryRepository.observeAllSongs().first()
        val folders = libraryRepository.observeAllFolders().first()
        val pool = PlaybackContext.pool(type, state.contextId.orEmpty(), songs, folders)
        val nextSongId = PlaybackContext.nextId(pool, currentSongId) ?: return false
        queueRepository.addToQueue(nextSongId)
        val entries = queueRepository.observeQueueWithSongs().first()
        val index = entries.indexOfLast { it.song.id == nextSongId }
        if (index < 0) return false
        jumpToIndex(entries, index, kind)
        return true
    }

    private suspend fun persistPositionNow() {
        val currentId = queueRepository.observePlaybackState().first().currentQueueItemId ?: return
        val displayPos = activeWindow.toDisplay(audioEngine.state.value.positionMs)
        lastPersistedPositionMs = displayPos
        queueRepository.setCurrentItem(currentId, displayPos)
        session.value.currentSong?.let { persistLongTrack(it, displayPos) }
    }

    /** Close the in-flight §14 listen. Idempotent — NATURAL then skipToNext still records NATURAL. */
    private fun finishListen(reason: ListenEndReason) {
        val sessionNow = session.value
        val song = sessionNow.currentSong
        if (song != null) {
            val pos = if (reason == ListenEndReason.NATURAL) 0L else sessionNow.positionMs
            scope.launch { persistLongTrack(song, pos) }
        }
        val practice = song?.let { s -> _effectivePractice.value?.takeIf { it.songId == s.id } }
        listenRecorder.finish(
            reason = reason,
            positionMs = sessionNow.positionMs,
            variantMode = sessionNow.playbackState.variantMode,
            stemsAltered = _stemMix.value.altered,
            tempoAtPlay = (practice?.speedPct ?: 100) / 100f,
            pitchAtPlay = (practice?.pitchSemitones ?: 0) + (practice?.pitchCents ?: 0) / 100f,
            outputDeviceKey = routeMonitor.deviceKey.value,
            contextType = sessionNow.playbackState.contextType,
            contextId = sessionNow.playbackState.contextId,
        )
    }

    private fun beginListen(song: Song) {
        val duration = activeWindow.displayDurationMs.takeIf { it > 0L } ?: song.durationMs
        listenRecorder.begin(song.id, song.folderId, duration, System.currentTimeMillis())
    }

    private suspend fun applyLaunchPolicy() {
        val persist = settings.observeValue(SettingsKeys.PERSISTENT_QUEUE).first() != "false"
        if (!persist) {
            queueRepository.clear()
            queueRepository.setCurrentItem(null, 0L)
        }
        val resume = settings.observeValue(SettingsKeys.RESUME_ON_LAUNCH).first() != "false"
        holdPrepare = persist && !resume
    }

    private suspend fun resolveStartMs(song: Song, displayStartMs: Long): Long {
        if (displayStartMs > 0L) return displayStartMs
        val enabled = settings.observeValue(SettingsKeys.LONG_TRACK_MEMORY).first() != "false"
        val minutes = settings.observeValue(SettingsKeys.LONG_TRACK_THRESHOLD_MIN).first()
            .toIntOrNull() ?: LongTrackMemory.DEFAULT_THRESHOLD_MIN
        val last = try {
            practiceRepository.observeState(song.id).first().lastPositionMs
        } catch (_: Throwable) {
            0L
        }
        return LongTrackMemory.resumePositionMs(
            durationMs = song.durationMs,
            lastPositionMs = last,
            thresholdMs = minutes * 60_000L,
            enabled = enabled,
        ) ?: 0L
    }

    private suspend fun persistLongTrack(song: Song, positionMs: Long) {
        val enabled = settings.observeValue(SettingsKeys.LONG_TRACK_MEMORY).first() != "false"
        val minutes = settings.observeValue(SettingsKeys.LONG_TRACK_THRESHOLD_MIN).first()
            .toIntOrNull() ?: LongTrackMemory.DEFAULT_THRESHOLD_MIN
        val stored = LongTrackMemory.storePositionMs(
            durationMs = song.durationMs,
            positionMs = positionMs,
            thresholdMs = minutes * 60_000L,
            enabled = enabled,
        ) ?: return
        try {
            practiceRepository.setLastPosition(song.id, stored)
        } catch (_: Throwable) {
        }
    }

    private suspend fun shuffleIds(
        ids: List<Long>,
        honorShuffleExclusions: Boolean,
        mode: ShuffleMode,
        recent: List<Long> = emptyList(),
    ): List<Long> {
        val songs = libraryRepository.observeAllSongs().first()
        val byId = songs.associateBy { it.id }
        val folders = if (honorShuffleExclusions) {
            libraryRepository.observeAllFolders().first()
        } else {
            emptyList()
        }
        val kept = ShuffleOrder.withoutExcluded(
            songs = ids.mapNotNull { byId[it] },
            folders = folders,
            honorExclusions = honorShuffleExclusions,
        ).map { it.id }.toSet()
        val allowed = ids.filter { id -> id !in byId || id in kept }
        val window = settings.observeValue(SettingsKeys.ANTI_REPEAT_WINDOW).first().toIntOrNull() ?: 32
        return ShuffleOrder.orderIds(
            ids = allowed,
            songs = songs,
            mode = mode,
            recentIds = recent,
            antiRepeatWindow = window,
        )
    }

    private companion object {
        const val RESTART_THRESHOLD_MS = 3_000L
        const val POSITION_PERSIST_QUANTUM_MS = 2_000L

        fun stemsIdentityUri(songId: Long): String = "stems:$songId"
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

/** Resolved stem mixer (§10): profile + saved mix + session tweaks. */
data class StemMixSnapshot(
    val rules: Map<String, StemMixRule> = emptyMap(),
    val masterDb: Float = 0f,
    val activeProfileId: Long? = null,
    val profiles: List<StemProfile> = emptyList(),
    val altered: Boolean = false,
)

/** Live speed-trainer run plus the settings defaults (§8.7 / §11). */
data class SpeedTrainerSnapshot(
    val run: SpeedTrainer.State = SpeedTrainer.State(),
    val defaults: SpeedTrainer.Config = SpeedTrainer.Config(),
)
