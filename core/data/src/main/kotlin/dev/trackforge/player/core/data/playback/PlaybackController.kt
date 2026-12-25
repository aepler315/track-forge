package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.LoopPlay
import dev.trackforge.player.core.common.Metronome
import dev.trackforge.player.core.common.PlayWindow
import dev.trackforge.player.core.common.PlayWindowResolver
import dev.trackforge.player.core.common.SilenceMeasure
import dev.trackforge.player.core.common.SpeedTrainer
import dev.trackforge.player.core.common.TapTempo
import dev.trackforge.player.core.common.TransitionPolicy
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.QueueOps
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.data.BlockedRoots
import dev.trackforge.player.core.data.SongAvailability
import dev.trackforge.player.core.data.scan.RootRecovery
import dev.trackforge.player.core.data.health.PlaybackHealthReporter
import dev.trackforge.player.core.data.output.AudioRouteMonitor
import dev.trackforge.player.core.data.stats.ListenEndReason
import dev.trackforge.player.core.data.stats.ListenRecorder
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.data.output.PlaybackDspBuilder
import dev.trackforge.player.engine.audio.DspConfig
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemMixRule
import dev.trackforge.player.core.model.VariantMode
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/**
 * Live transport session over the explicit queue (§9).
 *
 * Next-track resolution (§9.3) has one path, [resolveNext], shared by the prefetch tick, natural
 * end and manual skips: the next queue row, else the auto-continue target from the context cursor
 * (R9-04), else a repeat-queue wrap. Gapless / crossfade pre-opens that target
 * max(10 s, xf + 2 s) early; a gapless (xf = 0) cut is armed right after the pre-open so the engine
 * promotes sample-accurately at drain (§8.3). Any change to next() drops the pending lane (R9.3-02).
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
    /** §5 R5-04 recovery probe before a ROOT_UNAVAILABLE skip (BN-120). */
    private val rootRecovery: RootRecovery,
    /** §8.3b R8.3b-05: Library Health "decode failures" record (BN-233). */
    private val healthReporter: PlaybackHealthReporter = PlaybackHealthReporter.None,
) {
    private val playWhenReady = MutableStateFlow(false)
    /**
     * Bumped by every [seekTo], after the engine has taken the new position, so the session
     * emission that carries a new count also carries the position the seek landed on
     * ([PlaybackSession.seekCount], BN-300).
     */
    private val seekCount = MutableStateFlow(0L)
    /** §9: skip the first persisted-queue prepare when resume-on-launch is off. */
    private var holdPrepare = false
    /** §9 R9-12: with resume-on-launch off, the first start ignores the restored position. */
    private var ignoreSavedPositionOnce = false
    private var lastPersistedPositionMs: Long = -1L
    private var lastLongTrackPersistAtMs: Long = -1L

    // --- §9.3 pending next lane --------------------------------------------------------------
    /** URI we last asked the engine to pre-open (avoid thrashing prepareNext). */
    private var prefetchedNextUri: String? = null
    /** Queue row the pre-opened lane belongs to (null for an auto-continue target). */
    private var prefetchedNextItemId: Long? = null
    /** Auto-continue song pre-opened before it has a queue row (materialised on adopt). */
    private var prefetchedAutoSongId: Long? = null
    /** next() identity at pre-open time; any change drops the lane (R9.3-02). */
    private var prefetchedKey: NextKey? = null
    /** Gapless cut armed for the pending lane (beginTransition(0) sent). */
    private var gaplessArmed = false
    /** Last URI whose pre-open failed — not retried every tick. */
    private var prefetchFailedUri: String? = null
    /** True while the host itself moves the current row onto the pending lane (no disarm). */
    private var transitionInFlight = false
    /** When true, the currentId collector must not re-prepare (gapless adopt). */
    private var suppressPrepareForUri: String? = null
    /** Next prepare comes from an automatic advance — long-track memory must not apply (R9-13). */
    private var nextPrepareAutomatic = false

    /** §8.3b [R8.3b-05] consecutive items whose audio could not be opened or decoded. */
    private var consecutiveDecodeFailures = 0
    /** The next TrackBoundary is the engine's own cut past a decode error (not a good item). */
    private var boundaryAfterDecodeError = false
    /** The last failure was mid-track: the next successful prepare does not reset the streak. */
    private var afterMidTrackFailure = false

    /**
     * §5 R5-05 / R5-21: unreachable and removed roots, held hot (no per-tick root reads). Songs of
     * either are skipped at prepare with a toast.
     */
    private val blockedRoots: StateFlow<BlockedRoots> = libraryRepository.observeBlockedRoots()
        .stateIn(scope, SharingStarted.Eagerly, BlockedRoots())

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /**
     * BN-124 cold start: the restored current row whose root is unreachable, kept in place (not
     * skipped) until the user plays or the root comes back. Null otherwise.
     */
    private val heldUnavailable = MutableStateFlow<HeldUnavailable?>(null)

    /** True until the persisted current row has been handled once after process start. */
    private var launchRestorePending = true

    /**
     * One-shot user notices, shown by the app as toasts: a song skipped at prepare because its
     * file is missing or its storage is unavailable (§5 R5-05 / R5-20).
     */
    val notices: SharedFlow<String> = _notices

    /** §9 R9-20/R9-23 sleep timer "finish current track": no pre-open, pause at the item end. */
    private val _stopAfterCurrent = MutableStateFlow(false)
    val stopAfterCurrent: StateFlow<Boolean> = _stopAfterCurrent

    /** §9 R9-08 session-scoped anti-repeat history, oldest → newest (never persisted). */
    private val recentPlayed = ArrayDeque<Long>()

    /** In-memory eligibility filter for the global shuffle pool (privacy-visible songs, BN-052). */
    private var globalEligible: Set<Long>? = null

    private var focusGate: FocusGate = FocusGate.AlwaysGranted

    private val contextStore = PlaybackContextStore(settings)

    /** Library snapshot for context pools (refreshed on library change, not per tick). */
    private var librarySongs: List<Song> = emptyList()
    private var libraryFolders: List<Folder> = emptyList()
    private var librarySeen = false
    private var poolCache: Pair<PoolKey, List<Long>>? = null

    /** Transition and auto-continue settings held hot (§21.1: no per-tick settings reads). */
    private val transitionSettings: StateFlow<TransitionPolicy.Settings> = combine(
        settings.observeValue("playback.gapless"),
        settings.observeValue("playback.crossfadeManualSec"),
        settings.observeValue("playback.crossfadeShuffleSec"),
        settings.observeValue("playback.crossfadeNaturalSec"),
        settings.observeValue("playback.skipCrossfadeGapless"),
    ) { gapless, manual, shuffle, natural, skipGapless ->
        TransitionPolicy.Settings(
            gapless = gapless.toBooleanStrictOrNull() ?: true,
            crossfadeManualSec = manual.toIntOrNull() ?: 0,
            crossfadeShuffleSec = shuffle.toIntOrNull() ?: 0,
            crossfadeNaturalSec = natural.toIntOrNull() ?: 0,
            skipCrossfadeOnGaplessAlbums = skipGapless.toBooleanStrictOrNull() ?: true,
        )
    }.stateIn(scope, SharingStarted.Eagerly, TransitionPolicy.Settings())
    private val missingVariantSkip: StateFlow<Boolean> =
        settings.observeValue(SettingsKeys.MISSING_VARIANT_BEHAVIOR).map { MissingVariant.isSkip(it) }
            .stateIn(scope, SharingStarted.Eagerly, false)
    private val antiRepeatSetting: StateFlow<Int> =
        settings.observeValue(SettingsKeys.ANTI_REPEAT_WINDOW).map { it.toIntOrNull() ?: DEFAULT_ANTI_REPEAT }
            .stateIn(scope, SharingStarted.Eagerly, DEFAULT_ANTI_REPEAT)
    private val autoContinueOn: StateFlow<Boolean> =
        settings.observeValue(SettingsKeys.AUTO_CONTINUE).map { PlaybackContext.isOn(it) }
            .stateIn(scope, SharingStarted.Eagerly, true)

    /** Absolute play region for the prepared primary track. */
    private var activeWindow: PlayWindow = PlayWindow.full(0)
    /** Window used when pre-opening the next lane (promoted into [activeWindow] on adopt). */
    private var nextWindow: PlayWindow? = null

    /** Stem lanes currently prepared, in engine order. Cleared on song change. */
    private var activeStems: List<Stem> = emptyList()
    private var mixSongId: Long? = null
    /** §10 mixer state (profile + saved + tweaks) and its published snapshot. */
    private val stems = StemMixCoordinator(libraryRepository, settings)
    val stemMix: StateFlow<StemMixSnapshot> = stems.mixState

    /** §8.7/§11 speed-trainer run state and its published snapshot. */
    private val trainerRunner = SpeedTrainerCoordinator(settings, scope)
    val speedTrainer: StateFlow<SpeedTrainerSnapshot> = trainerRunner.snapshot
    private var activeLoop: PracticeLoop? = null
    private var wrappingLoop = false
    private var loopPlaysCompleted = 0
    private var loopExhausted = false
    private var lastLoopWrapCount = 0L
    private var currentLoops: List<PracticeLoop> = emptyList()
    /** §11 practice-memory state (effective per-song) and long-track resume. */
    private val practiceStore = PracticeCoordinator(practiceRepository, settings)
    val effectivePractice: StateFlow<PracticeState?> = practiceStore.effective
    /** Latest engine transport failure (§3.4) — latched until the next successful prepare. */
    val engineError: StateFlow<EnginePlaybackError?> =
        audioEngine.state.map { it.error }.stateIn(scope, SharingStarted.Eagerly, null)
    private val tapWallMs = ArrayDeque<Long>()

    val session: StateFlow<PlaybackSession> = combine(
        queueRepository.observeQueueWithSongs(),
        queueRepository.observePlaybackState(),
        combine(audioEngine.state, seekCount) { engine, seeks -> engine to seeks },
        playWhenReady,
        heldUnavailable,
    ) { entries, playbackState, (engine, seeks), whenReady, held ->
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
            currentUnavailable = held?.takeIf { it.queueItemId == current?.queueItem?.id }?.reason,
            seekCount = seeks,
        )
    }.stateIn(scope, SharingStarted.Eagerly, PlaybackSession())

    init {
        scope.launch {
            combine(libraryRepository.observeAllSongs(), libraryRepository.observeAllFolders()) { s, f -> s to f }
                .collect { (songs, folders) ->
                    librarySongs = songs
                    libraryFolders = folders
                    librarySeen = true
                    poolCache = null
                    restoredEligibleCache = null
                    prefetchPlan = null
                    prefetchFailedUri = null
                }
        }

        // BN-124: a held restored row is prepared (still paused) once its root is reachable again.
        scope.launch {
            blockedRoots.collect { blocked ->
                val held = heldUnavailable.value ?: return@collect
                if (held.rootId in blocked.unavailable) return@collect
                val entry = queueRepository.observeQueueWithSongs().first()
                    .firstOrNull { it.queueItem.id == held.queueItemId }
                heldUnavailable.value = null
                if (entry == null || queueRepository.observePlaybackState().first().currentQueueItemId != entry.queueItem.id) {
                    return@collect
                }
                if (audioEngine.state.value.preparedUri != null) return@collect
                prepareEntry(
                    entry,
                    queueRepository.observePlaybackState().first().positionMs,
                    holdIfUnavailable = !playWhenReady.value,
                )
            }
        }

        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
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
                    stems.onProfileSettingsChanged(id.toLongOrNull(), enter, profiles)
                    val songId = mixSongId
                    if (songId != null) {
                        loadMixLayers(songId, keepTweaks = true)
                    }
                    pushStemGains()
                }
        }

        // §19.3 Repeat: the setting is the single source of truth for PlaybackState.repeatMode.
        scope.launch {
            migrateRepeatSetting()
            settings.observeValue(SettingsKeys.REPEAT)
                .map { QueueSettings.parseRepeat(it) }
                .distinctUntilChanged()
                .collect { mode ->
                    if (queueRepository.observePlaybackState().first().repeatMode != mode) {
                        queueRepository.setRepeatMode(mode)
                    }
                }
        }

        scope.launch {
            applyLaunchPolicy()
            queueRepository.observePlaybackState()
                .map { it.currentQueueItemId }
                .distinctUntilChanged()
                .collect { currentId ->
                    // BN-124: only the first emission after launch is the restored row.
                    val restoring = launchRestorePending
                    launchRestorePending = false
                    if (heldUnavailable.value?.queueItemId != currentId) heldUnavailable.value = null
                    if (currentId == null) {
                        playWhenReady.value = false
                        finishListen(ListenEndReason.STOP)
                        audioEngine.release()
                        clearPrefetchState()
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
                        nextPrepareAutomatic = false
                        nextWindow?.let {
                            activeWindow = it
                            nextWindow = null
                        }
                        beginListen(entry.song)
                        if (playWhenReady.value && !audioEngine.state.value.isPlaying) {
                            // R11-20: a queue advance or library play never counts in (BN-211).
                            applyPracticeOverlay(entry.song, countIn = false)
                            audioEngine.play()
                        }
                        return@collect
                    }
                    val savedPosition = if (ignoreSavedPositionOnce) {
                        0L
                    } else {
                        queueRepository.observePlaybackState().first().positionMs
                    }
                    ignoreSavedPositionOnce = false
                    val automatic = nextPrepareAutomatic
                    nextPrepareAutomatic = false
                    prepareEntry(
                        entry,
                        savedPosition,
                        explicitStart = !automatic,
                        holdIfUnavailable = restoring && !playWhenReady.value,
                    )
                    if (heldUnavailable.value != null) return@collect
                    if (playWhenReady.value) {
                        // R11-20: a queue advance or library play never counts in (BN-211).
                        applyPracticeOverlay(entry.song, countIn = false)
                        audioEngine.play()
                    }
                }
        }

        scope.launch {
            audioEngine.state.collect { engine ->
                listenRecorder.onTransport(isAudible(engine))
            }
        }

        // §8.3b [R8.3b-01]: natural end, engine transitions and decode errors arrive as typed
        // transport events, one at a time in engine order (BN-232). They replace the polled
        // ended / transitionComplete latches, which a conflated state could merge.
        scope.launch {
            audioEngine.transportEvents.collect { event -> onTransportEvent(event) }
        }

        // §9.3 R9.3-02: any change to next() replaces or cancels the pending lane.
        scope.launch {
            combine(
                queueRepository.observeQueue(),
                queueRepository.observePlaybackState(),
            ) { items, state -> NextKey.of(items, state) }
                .distinctUntilChanged()
                .collect { key -> onNextKeyChanged(key) }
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
                    if (trainerRunner.running || activeLoop != null) return@collect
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
                    maybePersistLongTrack(displayPos)
                    if (lastPersistedPositionMs >= 0 &&
                        abs(displayPos - lastPersistedPositionMs) < POSITION_PERSIST_QUANTUM_MS
                    ) {
                        return@collect
                    }
                    // Fresh read: the session snapshot can lag an adoption and would revert it.
                    val currentId = queueRepository.observePlaybackState().first().currentQueueItemId
                        ?: return@collect
                    lastPersistedPositionMs = displayPos
                    queueRepository.setPosition(currentId, displayPos)
                }
        }
    }

    /** Attach the production audio-focus gate (§9.2); see [FocusGate]. */
    fun attachFocusGate(gate: FocusGate) {
        focusGate = gate
    }

    /**
     * Play in context (R9-05, tap default): sets the context to the list containing the song,
     * starts at it and keeps Up next. Auto-continue resumes after it once Up next drains.
     */
    fun playSong(
        songId: Long,
        variantMode: VariantMode? = null,
        contextType: String? = PlaybackContext.ALL_SONGS,
        contextId: String = "",
    ) {
        scope.launch {
            if (!beginPlayIntent()) return@launch
            finishListen(ListenEndReason.SKIP)
            dropPrefetch()
            if (variantMode != null) queueRepository.setVariantMode(variantMode)
            setContextCompact(contextType, contextId)
            if (contextType != null) newShuffleSeedIfShuffled()
            val id = queueRepository.startContext(listOf(songId))
            contextStore.setContextStartItemId(id)
        }
    }

    /** R9-05 *Play only*: plays the song with no context, so auto-continue has nothing to supply. */
    fun playOnly(songId: Long) = playSong(songId, contextType = null)

    /**
     * Start a new context from [songIds] (§9 / playlists / play-all). [shuffle] applies
     * [ShuffleOrder] using the settings shuffle mode. Up next survives (R9-05).
     * [honorShuffleExclusions] is for global pools — explicit album/folder shuffle passes false.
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
            if (!beginPlayIntent()) return@launch
            finishListen(ListenEndReason.SKIP)
            dropPrefetch()
            val ordered = if (shuffle) {
                val mode = configuredShuffleMode()
                queueRepository.setShuffleMode(mode)
                shuffleIds(ids, honorShuffleExclusions, mode, recent = recentPlayed.toList())
            } else {
                ids
            }
            if (ordered.isEmpty()) return@launch
            val type = contextType ?: PlaybackContext.LIST
            val rawId = when {
                contextId != null && !PlaybackContext.isListBacked(type) -> contextId
                PlaybackContext.isListBacked(type) -> PlaybackContext.encodeList(ids)
                else -> contextId.orEmpty()
            }
            setContextCompact(type, rawId)
            newShuffleSeedIfShuffled()
            val id = queueRepository.startContext(ordered)
            contextStore.setContextStartItemId(id)
        }
    }

    /**
     * Global shuffle (R9-07: Shuffle All shortcut, connect autoplay): the all-songs context with
     * shuffle on. Stores `all-songs` + empty id (never the expanded list) and materialises only the
     * first song; auto-continue draws the rest from the seeded pool. [eligibleSongIds] (e.g.
     * privacy-visible songs) narrows the pool for this session.
     */
    fun shuffleAll(eligibleSongIds: Collection<Long>? = null) {
        scope.launch {
            if (!beginPlayIntent()) return@launch
            finishListen(ListenEndReason.SKIP)
            dropPrefetch()
            val mode = configuredShuffleMode()
            queueRepository.setShuffleMode(mode)
            queueRepository.setContext(PlaybackContext.ALL_SONGS, "")
            globalEligible = eligibleSongIds?.toHashSet()
            contextStore.setPrivacyScoped(eligibleSongIds != null)
            poolCache = null
            val seed = Random.nextLong()
            contextStore.setSeed(seed)
            val state = queueRepository.observePlaybackState().first()
            val pool = contextPool(state)
            if (pool.isEmpty()) return@launch
            val order = ShuffleOrder.avoidRecent(
                ShuffleOrder.seededOrder(pool, librarySongsNow(), mode, seed),
                recentPlayed.toList(),
                antiRepeatWindow(),
            )
            // With auto-continue off nothing would follow the first song; materialise the whole
            // shuffled pool instead (BN-051).
            val materialise = if (autoContinueOn.value) order.take(1) else order
            val id = queueRepository.startContext(materialise)
            contextStore.setContextStartItemId(id)
        }
    }

    fun toggleShuffle() {
        scope.launch {
            val state = queueRepository.observePlaybackState().first()
            applyShuffle(if (state.shuffleMode == ShuffleMode.OFF) configuredShuffleMode() else ShuffleMode.OFF)
        }
    }

    fun setShuffleMode(mode: ShuffleMode) {
        scope.launch {
            if (mode != ShuffleMode.OFF) {
                settings.setValue(SettingsKeys.SHUFFLE_MODE, ShuffleOrder.encodeMode(mode))
            }
            applyShuffle(mode)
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
            applyRepeat(next)
        }
    }

    /** Media3 / remote repeat command (R9.1-07: OFF/ONE/ALL ↔ off/one/queue). */
    fun setRepeatMode(mode: RepeatMode) {
        scope.launch { applyRepeat(mode) }
    }

    /** §19.3 Play-next insertion applied for every surface (R19.3-01). Plays when nothing is current. */
    fun playNext(songId: Long) {
        scope.launch {
            if (queueRepository.observePlaybackState().first().currentQueueItemId == null) {
                playSongNow(songId)
                return@launch
            }
            val immediate = QueueSettings.isImmediatePlayNext(
                settings.observeValue(SettingsKeys.PLAY_NEXT_INSERTION).first(),
            )
            queueRepository.playNext(songId, immediate)
        }
    }

    /** Add to Queue (Enqueue); plays when nothing is current. Returns via [TapOutcome] in [onSongTapped]. */
    fun addToQueue(songId: Long) {
        scope.launch { enqueue(songId) }
    }

    /**
     * §19.3 Tap action on song, shared by every browse surface (R19.3-01). [contextType]/[contextId]
     * describe the list containing the song. [TapOutcome.ASK] means the caller shows the chooser
     * (Play in context · Play only · Play next · Add to queue).
     */
    suspend fun onSongTapped(songId: Long, contextType: String?, contextId: String = ""): TapOutcome {
        val action = QueueSettings.parseTapAction(settings.observeValue(SettingsKeys.TAP_ACTION).first())
        return when (action) {
            TapAction.PLAY_IN_CONTEXT -> {
                playSong(songId, contextType = contextType ?: PlaybackContext.ALL_SONGS, contextId = contextId)
                TapOutcome.PLAYED_IN_CONTEXT
            }
            TapAction.PLAY_ONLY -> {
                playOnly(songId)
                TapOutcome.PLAYED_ONLY
            }
            TapAction.ENQUEUE -> enqueue(songId)
            TapAction.ASK -> TapOutcome.ASK
        }
    }

    /**
     * Fire-and-forget [onSongTapped] for surfaces without their own chooser: [onAsk] shows one;
     * when null, Ask falls back to Play in context.
     */
    fun tapSong(songId: Long, contextType: String?, contextId: String = "", onAsk: ((Long) -> Unit)? = null) {
        scope.launch {
            if (onSongTapped(songId, contextType, contextId) == TapOutcome.ASK) {
                if (onAsk != null) {
                    onAsk(songId)
                } else {
                    playSong(songId, contextType = contextType ?: PlaybackContext.ALL_SONGS, contextId = contextId)
                }
            }
        }
    }

    fun playQueueItem(queueItemId: Long) {
        scope.launch {
            if (!beginPlayIntent()) return@launch
            val state = queueRepository.observePlaybackState().first()
            if (state.currentQueueItemId == queueItemId) {
                seekTo(0L)
                audioEngine.play()
                return@launch
            }
            val entries = queueRepository.observeQueueWithSongs().first()
            val index = entries.indexOfFirst { it.queueItem.id == queueItemId }
            if (index < 0) return@launch
            finishListen(ListenEndReason.SKIP)
            jumpToIndex(entries, index, TransitionPolicy.Kind.Manual)
        }
    }

    /**
     * §9.1 [R9.1-04] a session `seekTo(index, positionMs)` from a Media3 controller (notification,
     * Android Auto, a MediaController): the row the published timeline showed at that index.
     * A forward jump onto a CONTEXT row keeps the skipped explicit rows up next and moves the
     * cursor ([SessionTimeline.navigationOrder]); a history row replays as a manual previous.
     * [positionMs] ≤ 0 starts the row from the beginning. Unknown rows are ignored.
     */
    fun seekToQueueItem(queueItemId: Long, positionMs: Long = 0L) {
        scope.launch {
            val state = queueRepository.observePlaybackState().first()
            if (state.currentQueueItemId == queueItemId) {
                seekTo(positionMs.coerceAtLeast(0L))
                return@launch
            }
            val before = queueRepository.observeQueueWithSongs().first()
            if (before.none { it.queueItem.id == queueItemId }) return@launch
            SessionTimeline.navigationOrder(before.map { it.queueItem }, state.currentQueueItemId, queueItemId)
                ?.let { queueRepository.reorderAll(it) }
            val entries = queueRepository.observeQueueWithSongs().first()
            val index = entries.indexOfFirst { it.queueItem.id == queueItemId }
            if (index < 0) return@launch
            finishListen(ListenEndReason.SKIP)
            jumpToIndex(entries, index, TransitionPolicy.Kind.Manual, startPositionMs = positionMs.coerceAtLeast(0L))
        }
    }

    /**
     * Starts playback. [fromPracticeTransport] is true only for a Play press on the Practice
     * workspace transport: §11 [R11-20] / §8.7 [R8.7-07] count-in runs for that press alone, never
     * for a library play, a resume from the notification, headset, widget or Auto, a seek, a loop
     * wrap or a queue advance (BN-211).
     */
    fun play(fromPracticeTransport: Boolean = false) {
        scope.launch {
            if (!beginPlayIntent()) return@launch
            ensurePrepared()
            applyPracticeOverlay(session.value.currentSong, countIn = fromPracticeTransport)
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

    fun togglePlayPause(fromPracticeTransport: Boolean = false) {
        if (audioEngine.state.value.isPlaying) pause() else play(fromPracticeTransport)
    }

    fun seekTo(positionMs: Long) {
        // Seek releases the engine's next lane; the prefetch tick re-opens and re-arms it.
        dropPrefetch()
        val absolute = activeWindow.toAbsolute(positionMs)
        audioEngine.seekTo(absolute)
        // After the engine seek: the engine state already holds the new position (BN-300).
        seekCount.update { it + 1 }
        scope.launch { persistPositionNow() }
    }

    fun skipToNext() {
        scope.launch {
            val entries = queueRepository.observeQueueWithSongs().first()
            if (entries.isEmpty()) return@launch
            val state = queueRepository.observePlaybackState().first()
            val index = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
            if (index < 0) {
                finishListen(ListenEndReason.SKIP)
                jumpToIndex(entries, resolvePlayableIndex(entries, 0, state), TransitionPolicy.Kind.Manual)
                return@launch
            }
            val target = resolveNext(entries, state, index) ?: return@launch
            finishListen(ListenEndReason.SKIP)
            goTo(target, TransitionPolicy.Kind.Manual)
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
            finishListen(ListenEndReason.SKIP)
            jumpToIndex(entries, prevIndex, TransitionPolicy.Kind.Manual)
        }
    }

    fun stop() {
        playWhenReady.value = false
        audioEngine.pause()
        scope.launch {
            finishListen(ListenEndReason.STOP)
            persistPositionNow()
            clearPrefetchState()
            audioEngine.release()
            activeWindow = PlayWindow.full(0)
            nextWindow = null
        }
    }

    /**
     * §9 R9-20…R9-23 sleep timer with finish-current-track: nothing is pre-opened, no crossfade
     * starts, and at the end of the current item (or loop pass / repeat-one cycle) playback pauses
     * with the queue moved to the next item at 0. Cleared by [cancelStopAfterCurrent].
     */
    fun stopAfterCurrent() {
        _stopAfterCurrent.value = true
        dropPrefetch()
    }

    fun cancelStopAfterCurrent() {
        _stopAfterCurrent.value = false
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
            practiceStore.resetSong(songId)
            libraryRepository.deleteMix(songId)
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
            val practice = currentPractice(song)
            val result = TapTempo.fromTaps(
                intervals,
                lastSourceMs = session.value.positionMs,
                beatsPerBar = practice.timeSigNum.coerceAtLeast(1),
            ) ?: return@launch
            val save = settings.observeValue(SettingsKeys.TAP_TEMPO_SAVES_BPM).first()
                .toBooleanStrictOrNull() ?: true
            val next = practice.copy(bpm = result.bpm, downbeatOffsetMs = result.downbeatOffsetMs)
            practiceStore.adoptTransient(next, persist = save)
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
            trainerRunner.start(SpeedTrainer.start(cfg), song.id)
            mutatePractice(song.id) { it.copy(speedPct = trainerRunner.currentPct) }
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
        trainerRunner.stop()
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
            if (!swapOrPrepareVariant(current, session.value.positionMs, mode)) {
                queueRepository.setVariantMode(previous)
                val what = when (mode) {
                    VariantMode.MAIN -> "main version"
                    VariantMode.INST -> "instrumental"
                    VariantMode.STEMS -> "stems"
                }
                _notices.tryEmit("Could not open the $what of this song.")
            }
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
    ): Boolean {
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
            return true
        }

        // Drop a queued gapless prefetch — this is a same-song graph swap (R9.3-02/R9.3-04).
        dropPrefetch()

        val fadeMs = if (playing) swapMs else 0

        return if (mode == VariantMode.STEMS) {
            val stems = libraryRepository.stemsForSong(song.id)
            if (stems.isEmpty()) {
                swapToFile(song, expected, displayStartMs, fadeMs)
            } else {
                swapToStems(song, stems, displayStartMs, fadeMs)
            }
        } else {
            swapToFile(song, expected, displayStartMs, fadeMs)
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
            audioEngine.setNextWindowEnd(engineWindowEndMs(song, resolved.window))
        } catch (cancelled: CancellationException) {
            throw cancelled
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
        } catch (cancelled: CancellationException) {
            throw cancelled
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
        stems.updateTweak(stemName, rule)
        pushStemGains()
    }

    fun setStemMasterDb(masterDb: Float) {
        stems.setSessionMasterDb(masterDb)
        pushStemGains()
    }

    fun resetStemMix() {
        stems.resetMix(activeStems)
        pushStemGains()
    }

    fun setActiveStemProfile(id: Long?) {
        scope.launch {
            stems.resetSessionTweaks()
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
        if (activeLoop == null && !trainerRunner.running) return true
        repeat(delta) {
            onLoopPassCompleted(seek = false)
            if (loopExhausted) return@repeat
        }
        return true
    }

    private fun onLoopPassCompleted(seek: Boolean) {
        if (_stopAfterCurrent.value) {
            // R9-20: with finish-current-track armed, the end of a loop pass ends the timer wait.
            _stopAfterCurrent.value = false
            pause()
            return
        }
        val loop = activeLoop
        loopPlaysCompleted += 1
        if (trainerRunner.running) applyTrainerPass()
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
        if (!trainerRunner.running && activeLoop == null) return false
        val loop = activeLoop
        if (loop != null) {
            if (loopExhausted) return false
            loopPlaysCompleted += 1
            if (trainerRunner.running) applyTrainerPass()
            if (!LoopPlay.shouldWrap(loop.playCount, loopPlaysCompleted)) {
                loopExhausted = true
                loopPlaysCompleted = 0
                audioEngine.clearLoop()
                mutatePractice(loop.songId) { it.copy(activeLoopId = null) }
                return false
            }
        } else if (trainerRunner.running) {
            applyTrainerPass()
        }
        wrappingLoop = true
        seekTo(loop?.startMs ?: 0L)
        wrappingLoop = false
        if (playWhenReady.value && (trainerRunner.running || activeLoop != null)) {
            audioEngine.play()
        }
        return true
    }

    private fun applyTrainerPass() {
        val previous = trainerRunner.state
        val next = trainerRunner.pass()
        val songId = session.value.currentSong?.id ?: return
        if (next.currentPct != previous.currentPct) {
            scope.launch {
                mutatePractice(songId) { it.copy(speedPct = next.currentPct) }
                reapplyDspIfCurrent(songId)
            }
        }
        if (previous.running && !next.running) {
            playWhenReady.value = false
            audioEngine.pause()
        }
    }

    private fun stopTrainerIfSongChanged(songId: Long) {
        trainerRunner.stopIfSongChanged(songId)
    }

    // --- §9.3 next-track resolution -------------------------------------------------------------

    /** Where next() points: an existing queue row, or an auto-continue song without a row yet. */
    private sealed interface NextTarget {
        val song: Song

        data class Row(val entry: QueueEntry, val wrapsQueue: Boolean) : NextTarget {
            override val song: Song get() = entry.song
        }

        data class Auto(override val song: Song) : NextTarget
    }

    /** next() identity: anything that changes it invalidates a pending lane (R9.3-02). */
    private data class NextKey(
        val currentItemId: Long?,
        val followingItemId: Long?,
        val queueSize: Int,
        val repeatMode: RepeatMode,
        val shuffleMode: ShuffleMode,
        val variantMode: VariantMode,
        val contextType: String?,
        val contextId: String?,
    ) {
        companion object {
            fun of(items: List<QueueItem>, state: PlaybackState): NextKey {
                val ci = QueueOps.currentIndex(items, state.currentQueueItemId)
                return NextKey(
                    currentItemId = state.currentQueueItemId,
                    followingItemId = if (ci >= 0) items.getOrNull(ci + 1)?.id else null,
                    // Only matters while the queue is drained (auto-continue / wrap targets).
                    queueSize = if (ci >= 0 && ci + 1 >= items.size) items.size else -1,
                    repeatMode = state.repeatMode,
                    shuffleMode = state.shuffleMode,
                    variantMode = state.variantMode,
                    contextType = state.contextType,
                    contextId = state.contextId,
                )
            }
        }
    }

    private data class PoolKey(val type: String, val id: String, val eligible: Set<Long>?, val unavailableRoots: Set<Long>)

    /**
     * Single next() resolution (§9.3): the following queue row (missing-variant skip applied), else
     * the auto-continue target (R9-04), else a repeat-queue wrap to the first row. Repeat-one is
     * handled by callers (next() = current).
     */
    private suspend fun resolveNext(entries: List<QueueEntry>, state: PlaybackState, index: Int): NextTarget? {
        if (index < 0 || entries.isEmpty()) return null
        if (index + 1 < entries.size) {
            val playable = resolvePlayableIndex(entries, index + 1, state)
            return NextTarget.Row(entries[playable], wrapsQueue = playable <= index)
        }
        resolveAutoContinue(entries, state, index)?.let { return NextTarget.Auto(it) }
        if (state.repeatMode == RepeatMode.QUEUE) {
            val playable = resolvePlayableIndex(entries, wrapStartIndex(entries), state)
            return NextTarget.Row(entries[playable], wrapsQueue = true)
        }
        return null
    }

    /**
     * R9-11: repeat-queue loops the explicit queue plus the *current* context. History rows kept
     * from earlier contexts (before the row that started this context) are not part of the loop.
     */
    private suspend fun wrapStartIndex(entries: List<QueueEntry>): Int {
        val startId = contextStore.contextStartItemId() ?: return 0
        return entries.indexOfFirst { it.queueItem.id == startId }.coerceAtLeast(0)
    }

    /**
     * R9-04 / R9.1-03 auto-continue: the context song after the cursor (the last CONTEXT row at or
     * before the current row). Shuffled contexts walk the seeded permutation (§9.4 seed), skipping
     * songs already queued since the context started and preferring songs outside the anti-repeat
     * window (R9-08). Null when auto-continue is off, there is no context, or the pool is exhausted.
     */
    private suspend fun resolveAutoContinue(entries: List<QueueEntry>, state: PlaybackState, index: Int): Song? {
        if (!autoContinueOn.value) return null
        state.contextType ?: return null
        val pool = contextPool(state)
        if (pool.isEmpty()) return null
        val cursorSongId = (index downTo 0)
            .firstOrNull { entries[it].queueItem.source == QueueItemSource.CONTEXT }
            ?.let { entries[it].song.id }
            ?: entries.getOrNull(index)?.song?.id
        val nextId = if (state.shuffleMode == ShuffleMode.OFF) {
            nextInContextOrder(state, pool, cursorSongId)
        } else {
            val seed = contextStore.seed() ?: Random.nextLong().also { contextStore.setSeed(it) }
            val order = ShuffleOrder.seededOrder(pool, librarySongsNow(), state.shuffleMode, seed)
            val startId = contextStore.contextStartItemId()
            val startIndex = entries.indexOfFirst { it.queueItem.id == startId }.coerceAtLeast(0)
            val queued = entries.drop(startIndex).mapTo(HashSet()) { it.song.id }
            val cursorAt = order.indexOf(cursorSongId)
            val candidates = (order.drop(cursorAt + 1) + order.take(cursorAt + 1)).filter { it !in queued }
            pickAvoidingRecent(candidates, pool.size)
        } ?: return null
        return songById(nextId)?.takeIf { unplayableReason(it) == null }
    }

    /**
     * R9-04: the pool song after the cursor in context order. A cursor outside the filtered pool
     * (e.g. an EXCL_SHUFFLE song tapped in all-songs/search) is located in the unfiltered context
     * order, so auto-continue carries on after it instead of restarting at the top.
     */
    private suspend fun nextInContextOrder(state: PlaybackState, pool: List<Long>, cursorSongId: Long?): Long? {
        if (cursorSongId == null || cursorSongId in pool) return PlaybackContext.nextId(pool, cursorSongId ?: -1L)
        val type = state.contextType ?: return pool.firstOrNull()
        val id = state.contextId.orEmpty()
        val listIds = if (PlaybackContext.isCompactListId(id)) contextStore.listFor(id) ?: emptyList() else null
        val full = PlaybackContext.pool(type, id, librarySongsNow(), libraryFoldersNow(), listIds, honorExclusions = false)
        val at = full.indexOf(cursorSongId)
        if (at < 0) return pool.firstOrNull()
        val inPool = pool.toHashSet()
        return full.subList(at + 1, full.size).firstOrNull { it in inPool }
    }

    private fun pickAvoidingRecent(candidates: List<Long>, poolSize: Int): Long? {
        if (candidates.isEmpty()) return null
        val window = ShuffleOrder.effectiveWindow(antiRepeatSetting.value, poolSize)
        if (window <= 0) return candidates.first()
        return ShuffleOrder.avoidRecent(candidates, recentPlayed.toList(), window).first()
    }

    /** Resolve and move to [target] for an automatic or manual advance. */
    private suspend fun goTo(target: NextTarget, kind: TransitionPolicy.Kind, play: Boolean = true) {
        var resolved = target
        if (resolved is NextTarget.Row && resolved.wrapsQueue && reshuffleOnWrap()) {
            resolved = reshuffleForWrap() ?: resolved
        }
        when (resolved) {
            is NextTarget.Row -> {
                val entries = queueRepository.observeQueueWithSongs().first()
                val index = entries.indexOfFirst { it.queueItem.id == resolved.entry.queueItem.id }
                if (index >= 0) jumpToIndex(entries, index, kind, play)
            }
            is NextTarget.Auto -> {
                val id = materialiseAuto(resolved.song.id)
                val entries = queueRepository.observeQueueWithSongs().first()
                val index = entries.indexOfFirst { it.queueItem.id == id }
                if (index >= 0) jumpToIndex(entries, index, kind, play)
            }
        }
    }

    private suspend fun materialiseAuto(songId: Long): Long {
        transitionInFlight = true
        try {
            return queueRepository.appendContext(songId)
        } finally {
            transitionInFlight = false
        }
    }

    private suspend fun reshuffleOnWrap(): Boolean {
        val state = queueRepository.observePlaybackState().first()
        return state.shuffleMode != ShuffleMode.OFF &&
            settings.observeValue(SettingsKeys.RESHUFFLE_ON_WRAP).first() != "false"
    }

    /**
     * §9 reshuffle-on-wrap: new order for every other row of the current context loop (anti-repeat
     * applied) with the current row moved last, so the wrap target is the first row of the loop.
     * Earlier-context history stays in place ahead of it. Returns the new wrap target.
     */
    private suspend fun reshuffleForWrap(): NextTarget.Row? {
        val entries = queueRepository.observeQueueWithSongs().first()
        val state = queueRepository.observePlaybackState().first()
        val current = entries.firstOrNull { it.queueItem.id == state.currentQueueItemId }
        // Rows before the current context's start row are history of earlier contexts (R9-11).
        val wrapStart = wrapStartIndex(entries)
        val head = entries.take(wrapStart).filter { it !== current }
        val others = entries.drop(wrapStart).filter { it !== current }
        if (others.isEmpty()) return null
        val orderedSongs = shuffleIds(
            others.map { it.song.id },
            honorShuffleExclusions = false,
            mode = state.shuffleMode,
            recent = recentPlayed.toList(),
        )
        val ordered = head + assignRows(orderedSongs, others) + listOfNotNull(current)
        dropPrefetch()
        queueRepository.reorderAll(ordered.map { it.queueItem.id })
        contextStore.setSeed(Random.nextLong())
        val reordered = queueRepository.observeQueueWithSongs().first()
        // The loop's first row changed; keep the context start pointing at it so later wraps
        // (and shuffled auto-continue's "queued since start" set) still cover the whole loop.
        reordered.getOrNull(head.size)?.let { contextStore.setContextStartItemId(it.queueItem.id) }
        val first = resolvePlayableIndex(reordered, head.size, state)
        return reordered.getOrNull(first)?.let { NextTarget.Row(it, wrapsQueue = true) }
    }

    /** Map an ordered song-id list back onto queue rows (duplicates keep their relative order). */
    private fun assignRows(orderedSongIds: List<Long>, rows: List<QueueEntry>): List<QueueEntry> {
        val bySong = rows.groupByTo(LinkedHashMap()) { it.song.id }.mapValues { ArrayDeque(it.value) }
        val out = ArrayList<QueueEntry>(rows.size)
        for (id in orderedSongIds) bySong[id]?.removeFirstOrNull()?.let(out::add)
        bySong.values.forEach { out.addAll(it) }
        return out
    }

    private suspend fun jumpToIndex(
        entries: List<QueueEntry>,
        index: Int,
        kind: TransitionPolicy.Kind,
        play: Boolean = true,
        /** R9.1-04 positioned `seekTo(index, pos)`: a hard cut that prepares at this position. */
        startPositionMs: Long = 0L,
    ) {
        if (play && !beginPlayIntent()) return
        val target = entries[index]
        val state = queueRepository.observePlaybackState().first()
        if (state.currentQueueItemId == target.queueItem.id) {
            queueRepository.setCurrentItem(target.queueItem.id, positionMs = startPositionMs)
            seekTo(startPositionMs)
            if (play) audioEngine.play()
            return
        }

        val current = entries.firstOrNull { it.queueItem.id == state.currentQueueItemId }
        val policy = transitionSettings.value
        val shuffled = state.shuffleMode != ShuffleMode.OFF
        val xf = if (current == null) {
            0L
        } else {
            TransitionRules.crossfadeMs(kind, policy, current.song, target.song, shuffled)
        }
        val playing = audioEngine.state.value.isPlaying
        val crossfadeAllowed = play && startPositionMs <= 0L && xf > 0L && playing && current != null && !_stopAfterCurrent.value &&
            state.variantMode != VariantMode.STEMS
        if (crossfadeAllowed && openForManualCrossfade(target, state.variantMode)) {
            finishListen(ListenEndReason.SKIP)
            // §8.1: B's per-track DSP goes to its own front end; A's graph is not overwritten.
            // The adopted song's full config is applied on transitionComplete.
            pushNextGraphDsp(target.song)
            prefetchedNextItemId = target.queueItem.id
            prefetchedAutoSongId = null
            val uri = resolveVariantUri(target.song, state.variantMode)
            audioEngine.beginTransition(xf)
            suppressPrepareForUri = uri
            transitionInFlight = true
            try {
                queueRepository.setCurrentItem(target.queueItem.id, positionMs = 0L)
            } finally {
                transitionInFlight = false
            }
            if (audioEngine.state.value.transitionComplete) adoptTransitionedTrack(kind)
            return
        }

        // Hard cut. A gapless arm (or a pre-opened lane) for the target is dropped and the target
        // re-prepared: native BeginTransition(0) only promotes at drain, so reusing it here would
        // keep the old track audible (manual-skip-near-end). A native promote-now would avoid the
        // reopen (BN-053).
        dropPrefetch()
        if (kind != TransitionPolicy.Kind.Manual) nextPrepareAutomatic = true
        if (startPositionMs > 0L) ignoreSavedPositionOnce = false
        queueRepository.setCurrentItem(target.queueItem.id, positionMs = startPositionMs.coerceAtLeast(0L))
    }

    /**
     * R9-16 manual crossfade: use the pending lane when it already holds [target], otherwise open
     * the target on demand and wait up to [MANUAL_XF_READY_TIMEOUT_MS] for it; false = hard cut.
     */
    private suspend fun openForManualCrossfade(target: QueueEntry, mode: VariantMode): Boolean {
        val uri = resolveVariantUri(target.song, mode)
        val eng = audioEngine.state.value
        if (eng.hasNextPrepared && eng.nextUri == uri && !gaplessArmed) return true
        // A gapless arm would promote at drain instead of fading — reopen unarmed.
        audioEngine.cancelNext()
        clearPrefetchState()
        return try {
            val resolved = resolvePlayWindow(target.song, displayStartMs = 0L, overrideUri = uri)
            nextWindow = resolved.window
            audioEngine.prepareNext(uri, resolved.window.endMs, resolved.absoluteStartMs)
            audioEngine.setNextWindowEnd(engineWindowEndMs(target.song, resolved.window))
            var waited = 0L
            while (!audioEngine.state.value.hasNextPrepared && waited < MANUAL_XF_READY_TIMEOUT_MS) {
                delay(MANUAL_XF_POLL_MS)
                waited += MANUAL_XF_POLL_MS
            }
            val ok = audioEngine.state.value.hasNextPrepared && audioEngine.state.value.nextUri == uri
            if (ok) {
                prefetchedNextUri = uri
            } else {
                audioEngine.cancelNext()
                nextWindow = null
            }
            ok
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Timber.e(t, "manual crossfade prepareNext failed")
            nextWindow = null
            false
        }
    }

    private suspend fun onTransportEvent(event: TransportEvent) {
        when (event.type) {
            TransportEvent.Type.TrackBoundary -> {
                // R8.3b-03: metadata and the item transition switch when the boundary is audible.
                awaitPresentation(event)
                if (boundaryAfterDecodeError) {
                    boundaryAfterDecodeError = false
                } else {
                    consecutiveDecodeFailures = 0
                }
                if (audioEngine.state.value.transitionComplete) {
                    adoptTransitionedTrack(TransitionRules.automaticKind(session.value.playbackState.shuffleMode))
                }
            }
            TransportEvent.Type.EndOfStream -> {
                // R8.3b-03: the item's listen ends when its last sample is audible, on the same
                // timeline its TrackBoundary was adopted on (else a short item adopted late would
                // be ended at once and lose its listen).
                awaitPresentation(event)
                // Stale ends (an item already replaced by a prepare) carry an old token. The
                // engine posts the event just before it raises its ended flag, so a drain can
                // deliver it while [state] still shows ended = false; playing is already false
                // then. A seek back after the end (playing again) still drops it.
                val eng = audioEngine.state.value
                if (event.itemToken == audioEngine.currentItemToken() && (eng.ended || !eng.isPlaying)) {
                    consecutiveDecodeFailures = 0
                    onTrackEnded()
                }
            }
            TransportEvent.Type.DecodeError -> onPlaybackDecodeError(event)
            else -> Unit
        }
    }

    /** Waits until [event]'s presentation time (§8.3a), bounded so a bad timestamp never stalls. */
    private suspend fun awaitPresentation(event: TransportEvent) {
        val waitMs = (event.presentationNanos - audioEngine.monotonicNanos()) / 1_000_000L
        if (waitMs in 1..MAX_PRESENTATION_WAIT_MS) delay(waitMs)
    }

    /**
     * §8.3b [R8.3b-05] (BN-231/BN-233): the current item failed to decode mid-track. It is
     * recorded in Library Health. When the engine already cut to the pre-opened next item, the
     * TrackBoundary that follows adopts it; otherwise this hard-cuts to the next item like a
     * prepare-time failure. Three failures in a row stop playback.
     */
    private suspend fun onPlaybackDecodeError(event: TransportEvent) {
        if (!event.decodeErrorAdvanced && event.itemToken != audioEngine.currentItemToken()) return
        val state = queueRepository.observePlaybackState().first()
        val entry = queueRepository.observeQueueWithSongs().first()
            .firstOrNull { it.queueItem.id == state.currentQueueItemId } ?: return
        val uri = resolveVariantUri(entry.song, state.variantMode)
        runCatching { healthReporter.recordDecodeFailure(entry.song, uri) }
            .onFailure { Timber.w(it, "Library Health decode-failure record failed") }
        if (!event.decodeErrorAdvanced) {
            afterMidTrackFailure = true
            onDecodeFailure(entry, recorded = true)
            return
        }
        boundaryAfterDecodeError = true
        consecutiveDecodeFailures += 1
        val label = entry.song.title ?: entry.song.fileName
        if (consecutiveDecodeFailures >= MAX_CONSECUTIVE_DECODE_FAILURES) {
            Timber.w("Stopping: %d items in a row could not be decoded", consecutiveDecodeFailures)
            consecutiveDecodeFailures = 0
            playWhenReady.value = false
            // R8.3b-05 "stop with a PlaybackException": the engine cut to the next item itself,
            // so nothing is latched yet. Stop it with the failure latched, like the prepare path.
            audioEngine.rejectPreparation(uri, "Audio decoding failed")
            _notices.tryEmit("Playback stopped: $MAX_CONSECUTIVE_DECODE_FAILURES songs in a row could not be played.")
            return
        }
        _notices.tryEmit("Skipped the rest of \"$label\": it could not be decoded.")
    }

    private suspend fun onTrackEnded() {
        if (handlePracticeEnd()) return
        finishListen(ListenEndReason.NATURAL)
        val state = queueRepository.observePlaybackState().first()
        if (_stopAfterCurrent.value) {
            // R9-15/R9-22: sleep-timer expiry hard-cuts — pause and park on the next item at 0.
            _stopAfterCurrent.value = false
            playWhenReady.value = false
            dropPrefetch()
            // The advance itself stores position 0 on the next row; checkpointing the drained
            // engine position afterwards would park the next item at its end.
            if (!advanceAutomatically(state)) persistPositionNow()
            return
        }
        if (state.repeatMode == RepeatMode.ONE) {
            // R9.3-03: repeat-one restarts never crossfade; next() = current.
            seekTo(0L)
            session.value.currentSong?.let { beginListen(it) }
            if (playWhenReady.value) audioEngine.play()
            return
        }
        if (!advanceAutomatically(state)) {
            playWhenReady.value = false
            persistPositionNow()
        }
    }

    /**
     * Natural-end fallback (the engine ended without a promotion): promote a still-pending lane
     * that holds next(), otherwise hard-cut to it. False when nothing follows.
     */
    private suspend fun advanceAutomatically(state: PlaybackState): Boolean {
        val entries = queueRepository.observeQueueWithSongs().first()
        val index = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
        val target = resolveNext(entries, state, index) ?: return false
        val kind = TransitionRules.automaticKind(state.shuffleMode)
        val eng = audioEngine.state.value
        val uri = resolveVariantUri(target.song, state.variantMode)
        val lanePending = eng.hasNextPrepared && eng.nextUri == uri && playWhenReady.value
        val wrapReshuffle = target is NextTarget.Row && target.wrapsQueue && reshuffleOnWrap()
        if (lanePending && !wrapReshuffle) {
            when (target) {
                is NextTarget.Row -> {
                    prefetchedNextItemId = target.entry.queueItem.id
                    prefetchedAutoSongId = null
                }
                is NextTarget.Auto -> {
                    prefetchedNextItemId = null
                    prefetchedAutoSongId = target.song.id
                }
            }
            prefetchedNextUri = uri
            // The primary has drained, so a 0 ms arm promotes now; adoption follows.
            audioEngine.beginTransition(0L)
            gaplessArmed = true
            if (audioEngine.state.value.transitionComplete) adoptTransitionedTrack(kind)
            return true
        }
        goTo(target, kind, play = playWhenReady.value)
        return true
    }

    private suspend fun maybePrefetchAndArm(positionMs: Long, durationMs: Long) {
        val remaining = durationMs - positionMs
        if (remaining < 0) return
        val policy = transitionSettings.value
        // §21.1: nothing below matters until we are within the largest possible prepare lead.
        val maxXf = maxOf(policy.crossfadeManualSec, policy.crossfadeShuffleSec, policy.crossfadeNaturalSec)
            .coerceIn(0, 10) * 1_000L
        if (remaining > TransitionPolicy.prepareLeadMs(maxXf) + PREFETCH_MARGIN_MS) return
        if (_stopAfterCurrent.value) return
        if (transitionInFlight) return

        val snap = session.value
        // Fresh read: the session snapshot can lag a skip, and next() of the previous row would
        // be pre-opened onto the new one (BN-232: seen once transitions became events).
        val state = queueRepository.observePlaybackState().first()
        // R9.3-03: repeat-one loops by seek; stems lanes are not dual-lane prefetched (§8.3c).
        if (state.repeatMode == RepeatMode.ONE || state.variantMode == VariantMode.STEMS) return
        val entries = snap.queue
        val index = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
        if (index < 0) return
        val current = entries[index]

        val eng0 = audioEngine.state.value
        if (prefetchedNextUri != null && !eng0.hasNextPrepared && !eng0.transitionComplete) {
            // The engine dropped the lane (seek, cancel, variant swap) — re-open below.
            clearPrefetchState()
        }

        // §21.1: next() is resolved once per next() identity, not on every 100 ms poll.
        val key = NextKey.of(entries.map { it.queueItem }, state)
        val plan = prefetchPlan?.takeIf { it.key == key && it.policy == policy }
            ?: planPrefetch(key, policy, entries, state, index, current)
            ?: return
        val target = plan.target ?: return
        val next = target.song
        val variantUri = plan.variantUri
        val xf = plan.xf

        val lead = TransitionPolicy.prepareLeadMs(xf)
        if (remaining <= lead && prefetchedNextUri != variantUri && prefetchFailedUri != variantUri) {
            if (prefetchedNextUri != null) {
                audioEngine.cancelNext()
                clearPrefetchState()
            }
            prefetchedNextUri = variantUri
            prefetchedNextItemId = (target as? NextTarget.Row)?.entry?.queueItem?.id
            prefetchedAutoSongId = (target as? NextTarget.Auto)?.song?.id
            prefetchedKey = NextKey.of(entries.map { it.queueItem }, state)
            try {
                val resolved = resolvePlayWindow(next, displayStartMs = 0L, overrideUri = variantUri)
                nextWindow = resolved.window
                audioEngine.prepareNext(
                    variantUri,
                    resolved.window.endMs,
                    resolved.absoluteStartMs,
                )
                audioEngine.setNextWindowEnd(engineWindowEndMs(next, resolved.window))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Timber.e(t, "prepareNext failed")
                clearPrefetchState()
                nextWindow = null
                prefetchFailedUri = variantUri
                return
            }
            if (!audioEngine.state.value.hasNextPrepared) {
                // NativeAudioEngine swallows open errors: no lane = failed; never retry per tick.
                clearPrefetchState()
                prefetchFailedUri = variantUri
                return
            }
            // R8.3-02: the next song's trim/RG/tempo travel with its audio to the join.
            pushNextGraphDsp(next)
        }

        val eng = audioEngine.state.value
        val laneReady = eng.hasNextPrepared && eng.nextUri == variantUri && !eng.transitionComplete
        if (!laneReady) return

        if (xf <= 0L) {
            // §8.3 gapless: arm right after the pre-open so the engine cuts sample-accurately at
            // drain; adoption happens on transitionComplete.
            if (!gaplessArmed) {
                audioEngine.beginTransition(0L)
                gaplessArmed = true
            }
            return
        }

        if (remaining <= xf) {
            finishListen(ListenEndReason.NATURAL)
            pushNextGraphDsp(next)
            audioEngine.beginTransition(xf)
            suppressPrepareForUri = variantUri
            transitionInFlight = true
            try {
                val itemId = when (target) {
                    is NextTarget.Row -> target.entry.queueItem.id
                    is NextTarget.Auto -> queueRepository.appendContext(target.song.id).also {
                        prefetchedAutoSongId = null
                        prefetchedNextItemId = it
                    }
                }
                queueRepository.setCurrentItem(itemId, positionMs = 0L)
            } finally {
                transitionInFlight = false
            }
        }
    }

    /** Cached next() for the prefetch tick (target null = nothing to pre-open for this key). */
    private data class PrefetchPlan(
        val key: NextKey,
        val policy: TransitionPolicy.Settings,
        val target: NextTarget?,
        val variantUri: String,
        val xf: Long,
    )

    /**
     * Resolve next() for the tick and cache it. Returns null when the queue was just reshuffled
     * for a wrap (the next tick resolves against the new order).
     */
    private suspend fun planPrefetch(
        key: NextKey,
        policy: TransitionPolicy.Settings,
        entries: List<QueueEntry>,
        state: PlaybackState,
        index: Int,
        current: QueueEntry,
    ): PrefetchPlan? {
        val target = resolveNext(entries, state, index)
        if (target is NextTarget.Row && target.wrapsQueue && reshuffleOnWrap()) {
            // §9 reshuffle-on-wrap runs before the wrap target is pre-opened.
            reshuffleForWrap()
            return null
        }
        val none = PrefetchPlan(key, policy, target = null, variantUri = "", xf = 0L)
        val plan = when {
            target == null -> none
            unplayableReason(target.song) != null || target.song.docUri == current.song.docUri -> none
            else -> {
                val variantUri = resolveVariantUri(target.song, state.variantMode)
                val shuffled = state.shuffleMode != ShuffleMode.OFF
                val kind = TransitionRules.automaticKind(state.shuffleMode)
                val xf = TransitionRules.crossfadeMs(kind, policy, current.song, target.song, shuffled)
                // Gapless off and no crossfade: no pre-open, no arm — hard prepare at EOS.
                if (!policy.gapless && xf <= 0L) none else PrefetchPlan(key, policy, target, variantUri, xf)
            }
        }
        prefetchPlan = plan
        return plan
    }

    private suspend fun adoptTransitionedTrack(kind: TransitionPolicy.Kind) {
        val eng = audioEngine.state.value
        if (!eng.transitionComplete) return
        val uri = eng.preparedUri ?: return
        transitionInFlight = true
        try {
            val state = queueRepository.observePlaybackState().first()
            var entries = queueRepository.observeQueueWithSongs().first()
            var entry = prefetchedNextItemId?.let { id -> entries.firstOrNull { it.queueItem.id == id } }
            val autoSong = prefetchedAutoSongId
            if (entry == null && autoSong != null) {
                val id = queueRepository.appendContext(autoSong)
                entries = queueRepository.observeQueueWithSongs().first()
                entry = entries.firstOrNull { it.queueItem.id == id }
            }
            if (entry == null) {
                // Fallback: match by (variant) URI, preferring rows after the current one.
                val ci = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
                val ordered = entries.drop(ci.coerceAtLeast(0)) + entries.take(ci.coerceAtLeast(0))
                entry = ordered.firstOrNull { resolveVariantUri(it.song, state.variantMode) == uri }
            }
            if (entry == null) {
                // Nothing to adopt: release the latch so later transitions are not stalled.
                audioEngine.clearTransitionComplete()
                return
            }
            suppressPrepareForUri = uri
            nextWindow?.let {
                activeWindow = it
                nextWindow = null
            }
            // Crossfades switched the current row (and closed A's listen) when the fade started;
            // only a gapless promotion still has A as the current row here.
            val hostAlreadySwitched = state.currentQueueItemId == entry.queueItem.id
            if (!hostAlreadySwitched && kind != TransitionPolicy.Kind.Manual) {
                finishListen(ListenEndReason.NATURAL)
            }
            if (!hostAlreadySwitched) {
                val display = activeWindow.toDisplay(eng.positionMs)
                queueRepository.setCurrentItem(entry.queueItem.id, positionMs = display)
            }
            audioEngine.clearTransitionComplete()
            clearPrefetchState()
            // The incoming song's front end already runs its own DSP (configureNextDsp at
            // pre-open); re-applying here keeps lastDspSong/generation on the new song so a
            // later reapplyDsp targets it.
            applyDspForSong(entry.song)
            stopTrainerIfSongChanged(entry.song.id)
            beginListen(entry.song)
            Timber.d("Adopted transitioned track kind=%s uri=%s", kind, uri)
        } finally {
            transitionInFlight = false
        }
    }

    private fun onNextKeyChanged(key: NextKey) {
        val pending = prefetchedKey ?: return
        if (prefetchedNextUri == null) return
        if (transitionInFlight || audioEngine.state.value.transitionComplete) return
        // The host itself moved onto the pending lane (crossfade start / adoption).
        if (key.currentItemId != null && key.currentItemId == prefetchedNextItemId) return
        if (key != pending) dropPrefetch()
    }

    private var prefetchPlan: PrefetchPlan? = null

    /** Cancel the engine's pending lane and forget it (R9.3-02). */
    private fun dropPrefetch() {
        val hadLane = prefetchedNextUri != null || audioEngine.state.value.hasNextPrepared
        clearPrefetchState()
        prefetchFailedUri = null
        nextWindow = null
        if (hadLane) audioEngine.cancelNext()
    }

    private fun clearPrefetchState() {
        prefetchedNextUri = null
        prefetchedNextItemId = null
        prefetchedAutoSongId = null
        prefetchedKey = null
        prefetchPlan = null
        gaplessArmed = false
    }

    // --- shuffle / repeat ---------------------------------------------------------------------

    /**
     * §9 Shuffle toggle/mode change, applied to the upcoming rows in one reorder (R9.1-07):
     * shuffle-on keeps history, the current row and the user's Up-next rows in place and shuffles
     * the context continuation; shuffle-off restores context order from the current item.
     * A mode change while shuffled reshuffles with the new mode.
     */
    private suspend fun applyShuffle(requested: ShuffleMode) {
        val mode = if (requested == ShuffleMode.WITHIN_CONTEXT) ShuffleMode.SONGS else requested
        val state = queueRepository.observePlaybackState().first()
        if (state.shuffleMode == mode && mode == ShuffleMode.OFF) return
        queueRepository.setShuffleMode(mode)
        val entries = queueRepository.observeQueueWithSongs().first()
        val ci = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
        val upcoming = entries.drop(ci + 1)
        val user = upcoming.filter { it.queueItem.source != QueueItemSource.CONTEXT }
        val context = upcoming.filter { it.queueItem.source == QueueItemSource.CONTEXT }
        val newState = state.copy(shuffleMode = mode)
        val reorderedContext = if (mode != ShuffleMode.OFF) {
            contextStore.setSeed(Random.nextLong())
            // Reorders rows that are already queued; EXCL_SHUFFLE is applied where songs enter
            // the queue (global pools / auto-continue), so nothing is dropped or tail-appended here.
            val ids = shuffleIds(
                context.map { it.song.id },
                honorShuffleExclusions = false,
                mode = mode,
                recent = recentPlayed.toList(),
            )
            assignRows(ids, context)
        } else {
            contextStore.setSeed(null)
            val pool = if (state.contextType != null) contextPool(newState) else emptyList()
            val rank = HashMap<Long, Int>(pool.size)
            pool.forEachIndexed { i, id -> rank.putIfAbsent(id, i) }
            val pivot = entries.getOrNull(ci)?.song?.id?.let { rank[it] } ?: -1
            val n = pool.size.coerceAtLeast(1)
            // Rotate so songs after the current one in context order come first.
            context.withIndex().sortedWith(
                compareBy(
                    { (_, e) -> rank[e.song.id]?.let { (it - pivot - 1 + n) % n } ?: Int.MAX_VALUE },
                    { (i, _) -> i },
                ),
            ).map { it.value }
        }
        val newUpcoming = user + reorderedContext
        if (newUpcoming.map { it.queueItem.id } != upcoming.map { it.queueItem.id }) {
            queueRepository.reorderUpcoming(newUpcoming.map { it.queueItem.id })
        }
        dropPrefetch()
    }

    private suspend fun applyRepeat(mode: RepeatMode) {
        settings.setValue(SettingsKeys.REPEAT, QueueSettings.encodeRepeat(mode))
        queueRepository.setRepeatMode(mode)
        dropPrefetch()
    }

    /** First launch with the §19.3 Repeat setting: adopt the previously persisted row value. */
    private suspend fun migrateRepeatSetting() {
        if (settings.observeValue(KEY_REPEAT_MIGRATED).first() == "true") return
        val existing = queueRepository.observePlaybackState().first().repeatMode
        settings.setValue(SettingsKeys.REPEAT, QueueSettings.encodeRepeat(existing))
        settings.setValue(KEY_REPEAT_MIGRATED, "true")
    }

    private suspend fun configuredShuffleMode(): ShuffleMode =
        ShuffleOrder.parseMode(settings.observeValue(SettingsKeys.SHUFFLE_MODE).first())

    private suspend fun newShuffleSeedIfShuffled() {
        val shuffled = queueRepository.observePlaybackState().first().shuffleMode != ShuffleMode.OFF
        contextStore.setSeed(if (shuffled) Random.nextLong() else null)
    }

    // --- context ------------------------------------------------------------------------------

    /** Store the context with a bounded id: list-backed contexts go through the context store. */
    private suspend fun setContextCompact(type: String?, rawId: String) {
        if (type == null) {
            queueRepository.setContext(null, null)
            return
        }
        if (type == PlaybackContext.ALL_SONGS) {
            globalEligible = null
            contextStore.setPrivacyScoped(false)
        }
        val id = when {
            PlaybackContext.isListBacked(type) && !PlaybackContext.isCompactListId(rawId) ->
                contextStore.putList(PlaybackContext.parseList(rawId))
            rawId.length > PlaybackContext.MAX_CONTEXT_ID_LENGTH -> rawId.take(PlaybackContext.MAX_CONTEXT_ID_LENGTH)
            else -> rawId
        }
        queueRepository.setContext(type, id)
    }

    /** The current context's songs in context order (cached per context + library revision). */
    private suspend fun contextPool(state: PlaybackState): List<Long> {
        val type = state.contextType ?: return emptyList()
        val id = state.contextId.orEmpty()
        val eligible = if (type == PlaybackContext.ALL_SONGS) globalEligible ?: restoredEligible() else null
        val unavailable = blockedRoots.value.all
        val key = PoolKey(type, id, eligible, unavailable)
        poolCache?.let { (k, v) -> if (k == key) return v }
        val listIds = if (PlaybackContext.isCompactListId(id)) contextStore.listFor(id) ?: emptyList() else null
        var pool = PlaybackContext.pool(type, id, librarySongsNow(), libraryFoldersNow(), listIds)
        if (eligible != null) pool = pool.filter { it in eligible }
        // §5 R5-05: songs of an unreachable root are never an auto-continue target.
        if (unavailable.isNotEmpty()) {
            val unreachable = SongAvailability.unavailableSongIds(librarySongsNow(), unavailable, libraryFoldersNow())
            if (unreachable.isNotEmpty()) pool = pool.filter { it !in unreachable }
        }
        poolCache = key to pool
        return pool
    }

    /**
     * After process death the in-memory eligible set is gone but a privacy-scoped global shuffle
     * must stay scoped: re-derive it from the library as an unrevealed session (reveal is
     * session-only, §16), so restore never resurfaces private songs.
     */
    private suspend fun restoredEligible(): Set<Long>? {
        if (!contextStore.privacyScoped()) return null
        restoredEligibleCache?.let { return it }
        val visible = PrivacyFilter.visibleSongs(librarySongsNow(), libraryFoldersNow(), revealed = false)
        return visible.mapTo(HashSet()) { it.id }.also { restoredEligibleCache = it }
    }

    /** [restoredEligible] for the current library snapshot (dropped on library change). */
    private var restoredEligibleCache: Set<Long>? = null

    private suspend fun librarySongsNow(): List<Song> {
        if (!librarySeen) {
            librarySongs = libraryRepository.observeAllSongs().first()
            libraryFolders = libraryRepository.observeAllFolders().first()
            librarySeen = true
        }
        return librarySongs
    }

    private suspend fun libraryFoldersNow(): List<Folder> {
        librarySongsNow()
        return libraryFolders
    }

    private suspend fun songById(id: Long): Song? =
        librarySongsNow().firstOrNull { it.id == id }
            ?: session.value.queue.firstOrNull { it.song.id == id }?.song

    private fun antiRepeatWindow(): Int = antiRepeatSetting.value

    private suspend fun enqueue(songId: Long): TapOutcome {
        if (queueRepository.observePlaybackState().first().currentQueueItemId == null) {
            playSongNow(songId)
            return TapOutcome.PLAYED_FROM_ENQUEUE
        }
        queueRepository.addToQueue(songId)
        return TapOutcome.ENQUEUED
    }

    /** Start [songId] in the current context (nothing was current). */
    private fun playSongNow(songId: Long) {
        val state = session.value.playbackState
        playSong(songId, contextType = state.contextType ?: PlaybackContext.ALL_SONGS, contextId = state.contextId.orEmpty())
    }

    /** Sets playWhenReady after the focus gate grants (R9.2-01); false keeps transport paused. */
    private fun beginPlayIntent(): Boolean {
        holdPrepare = false
        if (!focusGate.requestFocus()) {
            playWhenReady.value = false
            Timber.w("Playback start refused: audio focus denied")
            return false
        }
        playWhenReady.value = true
        return true
    }

    private fun pushStemGains() {
        stems.pushGains(audioEngine, activeStems)
    }

    private fun clearStemSession() {
        activeStems = emptyList()
        mixSongId = null
        stems.clearSession()
    }

    private suspend fun loadMixLayers(songId: Long, keepTweaks: Boolean) =
        stems.loadLayers(songId, keepTweaks)

    /**
     * BN-107: the end the engine must enforce on the lane. A cue child (or a silence-trimmed
     * end) stops inside the file; without this the gapless join waited for the file's real
     * EOF, so a cue track played on through the following tracks' audio and the next cue
     * child then repeated it (D1 emulator run). 0 = play to EOF (full files keep their tail
     * even when the tag duration is short).
     */
    private fun engineWindowEndMs(song: Song, window: PlayWindow): Long =
        if (song.cueStartMs != null || window.endMs < song.durationMs) window.endMs else 0L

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
        val st = currentPractice(song)
        // R8.7-06: with no BPM (tag or tap tempo) the count-in is disabled, not run at a default tempo.
        val bars = if (countIn && st.bpm > 1f) {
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

    /**
     * Re-applies DSP for the current song with its live practice state (route change and
     * live settings changes, §12 R12-24 / §19.4). No-op when nothing is loaded.
     */
    suspend fun reapplyDsp() {
        // The song DSP was last applied for, not session.currentSong: the session is derived
        // from the queue DB flow and can lag a prepare that already applied the next song.
        val song = lastDspSong ?: session.value.currentSong ?: return
        val ticket = ++dspReapplyTicket
        val generation = dspApplyGeneration
        val config = buildDspFor(song)
        // Superseded while the build was suspended: a prepare / swap applied DSP (its config is
        // for the newer song), or a later re-apply started (it read newer settings).
        if (generation != dspApplyGeneration || ticket != dspReapplyTicket) return
        audioEngine.configureDsp(config)
    }

    /** Ticket of the most recently started [reapplyDsp]; only the newest one may apply. */
    private var dspReapplyTicket = 0L

    /** Song of the most recent [applyDspForSong]; target of [reapplyDsp]. Main-thread only. */
    private var lastDspSong: Song? = null

    /** Incremented by every DSP apply so a suspended [reapplyDsp] can detect it was superseded. */
    private var dspApplyGeneration = 0L

    private suspend fun applyDspForSong(song: Song) {
        lastDspSong = song
        dspApplyGeneration++
        audioEngine.configureDsp(buildDspFor(song))
    }

    /** §8.1 dual front end: per-track DSP of the pre-opened next song (its own front end). */
    private suspend fun pushNextGraphDsp(song: Song) {
        audioEngine.configureNextDsp(buildDspFor(song))
    }

    private suspend fun buildDspFor(song: Song): DspConfig {
        val profile = try {
            profileStore.resolveActive(routeMonitor.deviceKey.value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        val practice = practiceStore.effective.value?.takeIf { it.songId == song.id }
            ?: currentPractice(song)
        return dspBuilder.build(song, profile, practice, albumContext = albumContextFor(song))
    }

    /**
     * §8.8 R8.8-01 Smart ReplayGain context of [song], recomputed on every DSP build. The
     * playback state is a fresh single-row read; the queue comes from the hot session (a fresh
     * queue read joins the whole song table, too costly for 30 ms-debounced live re-applies) and
     * falls back to a fresh read only when the session has not caught up with the current row
     * (a queue replaced just before this prepare).
     */
    private suspend fun albumContextFor(song: Song): Boolean {
        val state = queueRepository.observePlaybackState().first()
        val hot = session.value.queue
        val entries = if (state.currentQueueItemId == null || hot.any { it.queueItem.id == state.currentQueueItemId }) {
            hot
        } else {
            queueRepository.observeQueueWithSongs().first()
        }
        val songs = entries.map { it.song }
        val currentIndex = entries.indexOfFirst { it.queueItem.id == state.currentQueueItemId }
        val index = ReplayGainContext.rowOf(song.id, songs, currentIndex)
        val previous = if (index < 0) songs.getOrNull(currentIndex) else null
        return ReplayGainContext.isAlbumContext(song, state.contextType, songs, index, previous)
    }

    private suspend fun memoryOn(): Boolean = practiceStore.memoryOn()

    private suspend fun formantDefault(): Boolean = practiceStore.formantDefault()

    /** R11-28 / R8.7-06: the song's tag BPM seeds an unset practice BPM (BN-261, BN-211 exit). */
    private suspend fun currentPractice(song: Song): PracticeState = practiceStore.current(song.id, song.tagBpm)

    private suspend fun loadPracticeSession(song: Song) {
        currentLoops = practiceStore.loadSession(song.id, song.tagBpm)
        refreshActiveLoop()
    }

    private suspend fun mutatePractice(songId: Long, transform: (PracticeState) -> PracticeState) {
        val next = transform(practiceStore.current(songId))
        practiceStore.publish(next)
        refreshActiveLoop()
        if (practiceStore.memoryOn()) practiceStore.persist(next)
    }

    private fun refreshActiveLoop() {
        val id = practiceStore.effective.value?.activeLoopId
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

    /**
     * [holdIfUnavailable]: the launch restore of a paused session (BN-124). A row whose root is
     * unreachable is then kept as the current row (position untouched, shown unavailable through
     * [PlaybackSession.currentUnavailable]) instead of being skipped; no toast, no engine error.
     */
    private suspend fun prepareEntry(
        entry: QueueEntry,
        displayStartMs: Long,
        explicitStart: Boolean = true,
        holdIfUnavailable: Boolean = false,
    ) {
        val song = entry.song
        stopTrainerIfSongChanged(song.id)
        heldUnavailable.value = null
        // Fresh root read (once per prepare, not per tick): a cold start can prepare the restored
        // item before the hot availability flow has emitted.
        var blockedNow = libraryRepository.observeBlockedRoots().first()
        var unplayable = unplayableReason(song, blockedNow)
        val rootId = song.rootId ?: libraryFolders.firstOrNull { it.id == song.folderId }?.rootId
        if (unplayable == SongAvailability.Reason.ROOT_UNAVAILABLE && rootId != null) {
            // BN-120: the card may be back since the root was recorded unavailable — probe it
            // once (tree-root query, off the audio thread) before skipping.
            val recovered = try {
                rootId in rootRecovery.recover(setOf(rootId))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Timber.w(t, "Root recovery probe failed")
                false
            }
            if (recovered) {
                blockedNow = blockedNow.copy(unavailable = blockedNow.unavailable - rootId)
                unplayable = unplayableReason(song, blockedNow)
            }
        }
        if (unplayable == SongAvailability.Reason.ROOT_UNAVAILABLE && holdIfUnavailable && rootId != null) {
            heldUnavailable.value = HeldUnavailable(entry.queueItem.id, rootId, unplayable)
            Timber.d("Restored row %d kept in place: its root %d is unavailable", entry.queueItem.id, rootId)
            return
        }
        if (unplayable != null) {
            // §5 R5-05 / R5-20 / R5-21: skip forward to the next playable row with a toast.
            if (skipUnplayable(entry, unplayable, blockedNow)) return
            // Nothing playable after it: surface the error instead of a silent no-op (§3.4).
            playWhenReady.value = false
            audioEngine.rejectPreparation(song.docUri, SongAvailability.engineErrorText(unplayable))
            return
        }
        if (skipMissingVariantIfNeeded(entry)) return

        if (mixSongId != song.id) {
            clearStemSession()
            mixSongId = song.id
            loadMixLayers(song.id, keepTweaks = false)
        }
        loadPracticeSession(song)
        val startMs = resolveStartMs(song, displayStartMs, explicitStart)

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
        clearPrefetchState()
        prefetchFailedUri = null
        nextWindow = null
        applyDspForSong(song)
        activeWindow = resolved.window
        // Engine duration = absolute EOS; start = absolute seek (cue + silence + resume).
        audioEngine.prepare(variantUri, resolved.window.endMs, resolved.absoluteStartMs)
        val failure = audioEngine.state.value.error
        if (failure != null && failure.stage == EngineFailureStage.PREPARE && failure.uri == variantUri) {
            onDecodeFailure(entry)
            return
        }
        // An item that opens fine is not yet a success when the previous one failed mid-track:
        // it must play (end of stream) before the R8.3b-05 streak resets (BN-233).
        if (!afterMidTrackFailure) consecutiveDecodeFailures = 0
        afterMidTrackFailure = false
        audioEngine.setWindowEnd(engineWindowEndMs(song, resolved.window))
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
        clearPrefetchState()
        prefetchFailedUri = null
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

    /** Why [song] cannot be opened now (missing / rule-excluded, or its root unreachable or removed), else null. */
    private fun unplayableReason(song: Song, blocked: BlockedRoots = blockedRoots.value): SongAvailability.Reason? {
        val folderRoots = if (song.rootId == null && !blocked.isEmpty) {
            SongAvailability.folderRoots(libraryFolders)
        } else {
            emptyMap()
        }
        return SongAvailability.unplayableReason(song, blocked, folderRoots)
    }

    /**
     * §5 R5-05 / R5-20: the current row cannot be opened. Moves to the next playable row
     * (wrapping only under repeat-queue, at most one pass), else to the context's auto-continue
     * target (a tapped song has no queue rows after it), and posts a toast. False when nothing
     * is playable; the caller then stops with an engine error.
     */
    private suspend fun skipUnplayable(
        entry: QueueEntry,
        reason: SongAvailability.Reason,
        blocked: BlockedRoots,
    ): Boolean {
        val label = entry.song.title ?: entry.song.fileName
        val why = SongAvailability.noticeClause(reason)
        val entries = queueRepository.observeQueueWithSongs().first()
        val index = entries.indexOfFirst { it.queueItem.id == entry.queueItem.id }
        val state = queueRepository.observePlaybackState().first()
        val playable = UnplayableSkip.nextPlayableIndex(entries.size, index, state.repeatMode == RepeatMode.QUEUE) {
            unplayableReason(entries[it].song, blocked) == null
        }
        if (playable != null) {
            _notices.tryEmit("Skipped \"$label\": $why.")
            nextPrepareAutomatic = true
            queueRepository.setCurrentItem(entries[playable].queueItem.id, 0L)
            return true
        }
        if (index >= 0) {
            val auto = resolveAutoContinue(entries, state, index)
            if (auto != null && unplayableReason(auto, blocked) == null) {
                _notices.tryEmit("Skipped \"$label\": $why.")
                nextPrepareAutomatic = true
                queueRepository.setCurrentItem(materialiseAuto(auto.id), 0L)
                return true
            }
        }
        _notices.tryEmit("Can't play \"$label\": $why.")
        return false
    }

    /**
     * §8.3b [R8.3b-05], §21.3 [R21.3-15]: the current item could not be opened or decoded. Hard-cut
     * to the next playable item (no listen is recorded for the failed one); after
     * [MAX_CONSECUTIVE_DECODE_FAILURES] in a row, stop with the engine error latched so the
     * session reports a PlaybackException. The song is recorded in Library Health "decode
     * failures" (BN-233) unless the caller already did.
     */
    private suspend fun onDecodeFailure(entry: QueueEntry, recorded: Boolean = false) {
        if (!recorded) {
            val uri = resolveVariantUri(entry.song, queueRepository.observePlaybackState().first().variantMode)
            runCatching { healthReporter.recordDecodeFailure(entry.song, uri) }
                .onFailure { Timber.w(it, "Library Health decode-failure record failed") }
        }
        consecutiveDecodeFailures += 1
        val label = entry.song.title ?: entry.song.fileName
        if (consecutiveDecodeFailures >= MAX_CONSECUTIVE_DECODE_FAILURES) {
            Timber.w("Stopping: %d items in a row could not be decoded", consecutiveDecodeFailures)
            consecutiveDecodeFailures = 0
            playWhenReady.value = false
            _notices.tryEmit("Playback stopped: $MAX_CONSECUTIVE_DECODE_FAILURES songs in a row could not be played.")
            return
        }
        val entries = queueRepository.observeQueueWithSongs().first()
        val index = entries.indexOfFirst { it.queueItem.id == entry.queueItem.id }
        val state = queueRepository.observePlaybackState().first()
        val next = UnplayableSkip.nextPlayableIndex(entries.size, index, state.repeatMode == RepeatMode.QUEUE) {
            unplayableReason(entries[it].song) == null
        }
        val targetId = when {
            next != null -> entries[next].queueItem.id
            index >= 0 -> resolveAutoContinue(entries, state, index)
                ?.takeIf { unplayableReason(it) == null }
                ?.let { materialiseAuto(it.id) }
            else -> null
        }
        if (targetId == null) {
            playWhenReady.value = false
            _notices.tryEmit("Can't play \"$label\": it could not be decoded.")
            return
        }
        _notices.tryEmit("Skipped \"$label\": it could not be decoded.")
        nextPrepareAutomatic = true
        queueRepository.setCurrentItem(targetId, 0L)
    }

    /** §10: auto-skip songs that lack the active variant; null playable → fall back to Main. */
    private suspend fun skipMissingVariantIfNeeded(entry: QueueEntry): Boolean {
        val entries = queueRepository.observeQueueWithSongs().first()
        val index = entries.indexOfFirst { it.queueItem.id == entry.queueItem.id }
        if (index < 0) return false
        val state = queueRepository.observePlaybackState().first()
        val playable = resolvePlayableIndex(entries, index, state)
        if (playable == index) return false
        finishListen(ListenEndReason.SKIP)
        // R9-15: a missing-variant auto-skip is automatic (hard cut, no long-track restore).
        nextPrepareAutomatic = true
        queueRepository.setCurrentItem(entries[playable].queueItem.id, 0L)
        return true
    }

    /**
     * §10 missing-variant skip: walk forward (wrapping under repeat-queue) to the first row with
     * the active variant. Availability is checked lazily, only for the candidate rows (§21.1).
     */
    private suspend fun resolvePlayableIndex(entries: List<QueueEntry>, from: Int, state: PlaybackState): Int {
        if (!missingVariantSkip.value || state.variantMode == VariantMode.MAIN) return from
        if (entries.isEmpty() || from !in entries.indices) return from
        val repeatQueue = state.repeatMode == RepeatMode.QUEUE
        var i = from
        repeat(entries.size) {
            if (hasVariant(entries[i].song, state.variantMode)) return i
            i += 1
            if (i >= entries.size) {
                if (!repeatQueue) return from
                i = 0
            }
        }
        return from
    }

    private suspend fun hasVariant(song: Song, mode: VariantMode): Boolean = when (mode) {
        VariantMode.MAIN -> true
        VariantMode.INST -> libraryRepository.instrumentalUri(song.id) != null
        VariantMode.STEMS -> libraryRepository.stemsForSong(song.id).isNotEmpty()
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

    private suspend fun ensurePrepared() {
        val sessionNow = session.value
        // BN-303: on a cold start a play (SystemUI resumption, Bluetooth PLAY, headset) can arrive
        // after the launch restore has held the row (Resume on launch off) but before the session
        // flow carries it. Read the persisted current row then, or the play is lost.
        val stored = if (sessionNow.currentEntry == null) queueRepository.observePlaybackState().first() else null
        val entry = sessionNow.currentEntry
            ?: stored?.currentQueueItemId?.let { id ->
                queueRepository.observeQueueWithSongs().first().firstOrNull { it.queueItem.id == id }
            }
            ?: return
        val prepared = audioEngine.state.value.preparedUri
        val mode = (stored ?: sessionNow.playbackState).variantMode
        val expected = playbackIdentityUri(entry.song, mode)
        if (prepared != expected && prepared != entry.song.docUri) {
            val start = if (ignoreSavedPositionOnce) 0L else stored?.positionMs ?: sessionNow.positionMs
            ignoreSavedPositionOnce = false
            prepareEntry(entry, start)
        }
    }

    private suspend fun persistPositionNow() {
        // BN-124: a held restored row has nothing prepared, so the engine position (0) is not
        // its position; pause / stop / becoming-noisy must not overwrite the saved one.
        if (heldUnavailable.value != null) return
        val currentId = queueRepository.observePlaybackState().first().currentQueueItemId ?: return
        val displayPos = activeWindow.toDisplay(audioEngine.state.value.positionMs)
        lastPersistedPositionMs = displayPos
        queueRepository.setPosition(currentId, displayPos)
        session.value.currentSong?.let { persistLongTrack(it, displayPos) }
    }

    /** §9 R9-13: checkpoint the long-track position while playing, at most every 10 s. */
    private suspend fun maybePersistLongTrack(displayPos: Long) {
        if (lastLongTrackPersistAtMs >= 0 && abs(displayPos - lastLongTrackPersistAtMs) < LONG_TRACK_PERSIST_MS) {
            return
        }
        lastLongTrackPersistAtMs = displayPos
        val song = session.value.currentSong ?: return
        persistLongTrack(song, displayPos)
    }

    /** Close the in-flight §14 listen. Idempotent — NATURAL then skipToNext still records NATURAL. */
    private fun finishListen(reason: ListenEndReason) {
        val sessionNow = session.value
        val song = sessionNow.currentSong
        if (song != null) {
            val pos = if (reason == ListenEndReason.NATURAL) 0L else sessionNow.positionMs
            scope.launch { persistLongTrack(song, pos) }
        }
        val practice = song?.let { s -> practiceStore.effective.value?.takeIf { it.songId == s.id } }
        listenRecorder.finish(
            reason = reason,
            positionMs = sessionNow.positionMs,
            variantMode = sessionNow.playbackState.variantMode,
            stemsAltered = stems.mixState.value.altered,
            tempoAtPlay = (practice?.speedPct ?: 100) / 100f,
            pitchAtPlay = (practice?.pitchSemitones ?: 0) + (practice?.pitchCents ?: 0) / 100f,
            outputDeviceKey = routeMonitor.deviceKey.value,
            contextType = sessionNow.playbackState.contextType,
            contextId = sessionNow.playbackState.contextId?.take(PlaybackContext.MAX_CONTEXT_ID_LENGTH),
        )
    }

    /**
     * §14 listening time accrues while the current item is audible. A failed pre-open of the next
     * item (PREPARE_NEXT) latches an error while the primary keeps playing, so it must not stop
     * the current listen (G3 review; the item is retried by the full prepare at the boundary).
     */
    private fun isAudible(engine: EnginePlaybackState): Boolean =
        engine.isPlaying && !engine.isBuffering &&
            (engine.error == null || engine.error.stage == EngineFailureStage.PREPARE_NEXT)

    private fun beginListen(song: Song) {
        val duration = activeWindow.displayDurationMs.takeIf { it > 0L } ?: song.durationMs
        listenRecorder.begin(song.id, song.folderId, duration, System.currentTimeMillis())
        val engine = audioEngine.state.value
        listenRecorder.onTransport(isAudible(engine))
        lastLongTrackPersistAtMs = -1L
        // R9-08 session anti-repeat history (idempotent for re-adopts of the same song).
        if (recentPlayed.lastOrNull() != song.id) {
            recentPlayed.remove(song.id)
            recentPlayed.addLast(song.id)
            while (recentPlayed.size > ShuffleOrder.MAX_ANTI_REPEAT) recentPlayed.removeFirst()
        }
    }

    private suspend fun applyLaunchPolicy() {
        val persist = settings.observeValue(SettingsKeys.PERSISTENT_QUEUE).first() != "false"
        if (!persist) {
            queueRepository.clear()
            queueRepository.setCurrentItem(null, 0L)
        }
        val resume = settings.observeValue(SettingsKeys.RESUME_ON_LAUNCH).first() != "false"
        holdPrepare = persist && !resume
        // R9-12: resume off → the restored item starts from its long-track position or 0.
        ignoreSavedPositionOnce = persist && !resume
    }

    /**
     * R9-13 precedence: an explicit resume position wins; otherwise long-track memory, but only on
     * an explicit start — never on automatic advance.
     */
    private suspend fun resolveStartMs(song: Song, displayStartMs: Long, explicitStart: Boolean): Long {
        if (displayStartMs > 0L) return displayStartMs
        if (!explicitStart) return 0L
        return practiceStore.longTrackResumeMs(song, playableDurationMs(song))
    }

    private suspend fun persistLongTrack(song: Song, positionMs: Long) {
        practiceStore.storeLongTrackPosition(song, positionMs, playableDurationMs(song))
    }

    /** R9-13: playable duration — the cue region for cue children. */
    private fun playableDurationMs(song: Song): Long {
        val start = song.cueStartMs
        val end = song.cueEndMs
        if (start != null && end != null && end > start) return end - start
        return song.durationMs
    }

    private suspend fun shuffleIds(
        ids: List<Long>,
        honorShuffleExclusions: Boolean,
        mode: ShuffleMode,
        recent: List<Long> = emptyList(),
    ): List<Long> {
        val songs = librarySongsNow()
        val byId = songs.associateBy { it.id }
        val folders = if (honorShuffleExclusions) libraryFoldersNow() else emptyList()
        val kept = ShuffleOrder.withoutExcluded(
            songs = ids.mapNotNull { byId[it] },
            folders = folders,
            honorExclusions = honorShuffleExclusions,
        ).map { it.id }.toSet()
        val allowed = ids.filter { id -> id !in byId || id in kept }
        return ShuffleOrder.orderIds(
            ids = allowed,
            songs = songs,
            mode = mode,
            recentIds = recent,
            antiRepeatWindow = antiRepeatWindow(),
        )
    }

    private companion object {
        const val RESTART_THRESHOLD_MS = 3_000L
        const val MAX_CONSECUTIVE_DECODE_FAILURES = 3

        /** Longest wait for a TrackBoundary's presentation time (§8.3a: A2DP is ~200 ms). */
        const val MAX_PRESENTATION_WAIT_MS = 1_000L
        const val POSITION_PERSIST_QUANTUM_MS = 2_000L
        const val LONG_TRACK_PERSIST_MS = 10_000L
        const val PREFETCH_MARGIN_MS = 1_000L
        const val MANUAL_XF_READY_TIMEOUT_MS = 500L
        const val MANUAL_XF_POLL_MS = 50L
        const val DEFAULT_ANTI_REPEAT = 32
        const val KEY_REPEAT_MIGRATED = "playback.internal.repeatMigrated"

        fun stemsIdentityUri(songId: Long): String = "stems:$songId"
    }
}

/** BN-124: a restored current row kept in place while its root [rootId] is unreachable. */
internal data class HeldUnavailable(val queueItemId: Long, val rootId: Long, val reason: SongAvailability.Reason)

data class PlaybackSession(
    val currentEntry: QueueEntry? = null,
    val queue: List<QueueEntry> = emptyList(),
    val playbackState: PlaybackState = PlaybackState(),
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playWhenReady: Boolean = false,
    /**
     * Why the current row cannot play, when it was restored at launch onto an unreachable root
     * and kept in place (BN-124); null otherwise. UIs render the row as unavailable.
     */
    val currentUnavailable: SongAvailability.Reason? = null,
    /**
     * How many seeks [PlaybackController.seekTo] has applied (BN-300). Session adapters compare it
     * with the last value they published to tell a seek from playback progress: a drag moves the
     * position in steps far smaller than Media3's own 1 s discontinuity threshold.
     */
    val seekCount: Long = 0L,
) {
    val currentSong: Song? get() = currentEntry?.song
}
