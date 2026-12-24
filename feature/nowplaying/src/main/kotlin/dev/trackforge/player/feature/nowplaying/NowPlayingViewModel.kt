package dev.trackforge.player.feature.nowplaying

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.lyrics.LyricsRepository
import dev.trackforge.player.core.data.lyrics.LyricsView
import dev.trackforge.player.core.data.PracticeRepository
import dev.trackforge.player.core.data.waveform.WaveformRepository
import dev.trackforge.player.core.data.waveform.WaveformView
import dev.trackforge.player.core.common.LoopEdit
import dev.trackforge.player.core.common.LoopPlay
import dev.trackforge.player.core.common.ReplayGain
import dev.trackforge.player.core.common.SongRating
import dev.trackforge.player.core.common.SpeedTrainer
import dev.trackforge.player.core.common.TechReadout
import dev.trackforge.player.core.data.health.VariantCandidate
import dev.trackforge.player.core.data.health.VariantGap
import dev.trackforge.player.core.data.health.VariantGapFinder
import dev.trackforge.player.core.data.playback.PlaybackContext
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackPresentation
import dev.trackforge.player.core.data.playback.PlaybackSession
import dev.trackforge.player.core.data.playback.SleepTimerController
import dev.trackforge.player.core.data.playback.SpeedTrainerSnapshot
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeMarker
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.SavedMix
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemMixRule
import dev.trackforge.player.core.model.StemProfile
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.VariantMode
import dev.trackforge.player.core.model.VariantType
import dev.trackforge.player.core.settings.LyricsFontSize
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject

data class NowPlayingUiState(
    val currentSong: Song? = null,
    val playbackError: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val variantMode: VariantMode = VariantMode.MAIN,
    val hasInstrumental: Boolean = false,
    val hasStems: Boolean = false,
    val stemSet: StemSet? = null,
    val stems: List<Stem> = emptyList(),
    val stemRegistry: List<StemRegistryEntry> = emptyList(),
    val currentMix: Map<String, StemMixRule> = emptyMap(),
    val masterDb: Float = 0f,
    val stemProfiles: List<StemProfile> = emptyList(),
    val activeProfileId: Long? = null,
    val stemsAltered: Boolean = false,
    val loops: List<PracticeLoop> = emptyList(),
    val markers: List<PracticeMarker> = emptyList(),
    val practiceState: PracticeState? = null,
    val speedTrainer: SpeedTrainerSnapshot = SpeedTrainerSnapshot(),
    val waveform: WaveformView = WaveformView(),
    val pendingLoopA: Long? = null,
    val pendingLoopB: Long? = null,
    val lyrics: LyricsView = LyricsView(),
    val lyricsButton: Boolean = true,
    val lyricsFontSp: Int = 16,
    val syncedHighlight: Boolean = true,
    val tapLineToSeek: Boolean = true,
    val incognito: Boolean = false,
    val shuffleMode: ShuffleMode = ShuffleMode.OFF,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val playingFrom: String = "Playing from Queue",
    val contextTab: String = "songs",
    val techReadout: String = "",
    val showRating: Boolean = true,
    val showFavorite: Boolean = true,
    /** §19.8 NP rows, art gestures and haptics (BN-265). */
    val chrome: NowPlayingChrome = NowPlayingChrome(),
)

/**
 * Now Playing: transport (§9/§18.4) + stem mixer (§10) + practice-suite overlay (§11).
 * Transport and variant/stem switching go through [PlaybackController] so the native
 * engine and Media3 session stay consistent.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class NowPlayingViewModel @Inject constructor(
    private val playbackController: PlaybackController,
    private val presentation: PlaybackPresentation,
    private val libraryRepository: LibraryRepository,
    private val practiceRepository: PracticeRepository,
    private val waveformRepository: WaveformRepository,
    private val settings: SettingsRepository,
    private val lyricsRepository: LyricsRepository,
    private val privacy: PrivacyController,
    private val sleepTimer: SleepTimerController,
    private val variantGaps: VariantGapFinder,
) : ViewModel() {

    private val pendingLoopA = MutableStateFlow<Long?>(null)
    private val pendingLoopB = MutableStateFlow<Long?>(null)
    private val pendingFlow = combine(pendingLoopA, pendingLoopB) { a, b -> a to b }

    init {
        presentation.phone
            .map { it.currentSong?.id }
            .distinctUntilChanged()
            .onEach { id ->
                pendingLoopA.value = null
                pendingLoopB.value = null
                if (id != null) {
                    val song = presentation.phone.value.currentSong
                    if (song != null && song.id == id) {
                        viewModelScope.launch { lyricsRepository.resolve(song) }
                    }
                }
            }
            .launchIn(viewModelScope)
    }

    // The per-song flows (Room queries, settings, lyrics, waveform) are built once per song.
    // Keying them on the whole session restarted all of them on every position tick, which on
    // tf35 re-ran a failing ALAC waveform decode about twice a second (BN-283). Session-only
    // fields (position, play state, queue context) are combined in at the end.
    val uiState: StateFlow<NowPlayingUiState> = presentation.phone
        .map { it.currentSong }
        .distinctUntilChanged()
        .flatMapLatest { song ->
            if (song == null) {
                presentation.phone.map { session -> session.toUiState(
                    variantMode = VariantMode.MAIN,
                    hasInstrumental = false,
                    hasStems = false,
                    stemSet = null,
                    stems = emptyList(),
                    stemRegistry = emptyList(),
                    currentMix = emptyMap(),
                    masterDb = 0f,
                    stemProfiles = emptyList(),
                    activeProfileId = null,
                    stemsAltered = false,
                    loops = emptyList(),
                    markers = emptyList(),
                    practiceState = null,
                    speedTrainer = playbackController.speedTrainer.value,
                    waveform = WaveformView(),
                    pendingLoopA = null,
                    pendingLoopB = null,
                ) }
            } else {
                val stemsFlow = libraryRepository.observeStemSet(song.id).flatMapLatest { set ->
                    if (set == null) flowOf(emptyList()) else libraryRepository.observeStems(set.id)
                }
                val libraryFlow = combine(
                    libraryRepository.observeVariants(song.id),
                    libraryRepository.observeStemSet(song.id),
                    stemsFlow,
                    libraryRepository.observeStemRegistry(),
                    playbackController.stemMix,
                ) { variants, stemSet, stems, registry, mix ->
                    LibrarySubState(
                        hasInstrumental = variants.any { it.type == VariantType.INSTRUMENTAL },
                        stemSet = stemSet,
                        stems = stems,
                        stemRegistry = registry,
                        currentMix = mix.rules,
                        masterDb = mix.masterDb,
                        stemProfiles = mix.profiles,
                        activeProfileId = mix.activeProfileId,
                        stemsAltered = mix.altered,
                    )
                }

                val practiceFlow = combine(
                    practiceRepository.observeLoops(song.id),
                    practiceRepository.observeMarkers(song.id),
                    playbackController.effectivePractice,
                ) { loops, markers, effective ->
                    PracticeSubState(
                        loops,
                        markers,
                        effective?.takeIf { it.songId == song.id } ?: PracticeState(songId = song.id),
                    )
                }

                val lyricsPrefs = combine(
                    settings.observeValue(SettingsKeys.NP_LYRICS_BUTTON),
                    settings.observeValue(SettingsKeys.LYRICS_FONT_SIZE),
                    settings.observeValue(SettingsKeys.SYNCED_HIGHLIGHT),
                    settings.observeValue(SettingsKeys.TAP_LINE_TO_SEEK),
                ) { btn, font, hi, tap ->
                    LyricsPrefs(
                        button = btn != "false",
                        fontSp = LyricsFontSize.parseSp(font),
                        highlight = hi != "false",
                        tapToSeek = tap != "false",
                    )
                }
                val techPrefs = combine(
                    settings.observeValue(SettingsKeys.NP_TECH_READOUT),
                    settings.observeValue("audio.bitDepth"),
                    settings.observeValue("audio.sampleRate"),
                    settings.observeValue("eq.enabled"),
                    settings.observeValue("audio.replayGainMode"),
                ) { show, bits, rate, eq, rg ->
                    TechPrefs(
                        show = show != "false",
                        outBits = when (bits) {
                            "16" -> 16
                            "24" -> 24
                            "32f" -> 32
                            else -> null
                        },
                        outHz = rate.toIntOrNull()?.takeIf { it > 0 },
                        eq = eq == "true",
                        rg = ReplayGain.parseMode(rg) != ReplayGain.Mode.Off,
                    )
                }
                val songExtras = combine(
                    libraryFlow,
                    practiceFlow,
                    playbackController.speedTrainer,
                    waveformRepository.observe(song),
                    pendingFlow,
                ) { lib, practice, trainer, wave, pending -> SongExtras(lib, practice, trainer, wave, pending) }
                // Only this song's sessions: a newer song is handled by the next flatMapLatest.
                val songSessions = presentation.phone.filter { it.currentSong?.id == song.id }
                val base = combine(songSessions, songExtras) { session, extras ->
                    val (lib, practice, trainer, wave, pending) = extras
                    session.toUiState(
                        variantMode = session.playbackState.variantMode,
                        hasInstrumental = lib.hasInstrumental,
                        hasStems = lib.stemSet != null,
                        stemSet = lib.stemSet,
                        stems = lib.stems,
                        stemRegistry = lib.stemRegistry,
                        currentMix = lib.currentMix,
                        masterDb = lib.masterDb,
                        stemProfiles = lib.stemProfiles,
                        activeProfileId = lib.activeProfileId,
                        stemsAltered = lib.stemsAltered,
                        loops = practice.loops,
                        markers = practice.markers,
                        practiceState = practice.state,
                        speedTrainer = trainer,
                        waveform = wave,
                        pendingLoopA = pending.first,
                        pendingLoopB = pending.second,
                    )
                }
                val chromePrefs = combine(NowPlayingChrome.KEYS.map { settings.observeValue(it) }) { values ->
                    NowPlayingChrome.parse(values.toList())
                }
                combine(base, lyricsRepository.observe(song.id), lyricsPrefs, techPrefs) { ui, lyrics, prefs, tech ->
                    val tempo = (ui.practiceState?.speedPct ?: 100) / 100f
                    ui.copy(
                        lyrics = lyrics,
                        lyricsButton = prefs.button,
                        lyricsFontSp = prefs.fontSp,
                        syncedHighlight = prefs.highlight,
                        tapLineToSeek = prefs.tapToSeek,
                        techReadout = if (tech.show) {
                            TechReadout.line(
                                codec = song.codec,
                                sourceBitDepth = song.bitDepth,
                                sourceHz = song.sampleRate,
                                outputBitDepth = tech.outBits,
                                outputHz = tech.outHz,
                                eq = tech.eq,
                                rg = tech.rg,
                                tempoRatio = tempo,
                            )
                        } else {
                            ""
                        },
                    )
                }.let { inner ->
                    combine(inner, chromePrefs) { ui, chrome ->
                        ui.copy(showRating = chrome.showRating, showFavorite = chrome.showFavorite, chrome = chrome)
                    }
                }
            }
        }
        .let { inner ->
            combine(
                inner,
                privacy.state,
                playbackController.engineError,
                presentation.phone.map { it.currentUnavailable != null }.distinctUntilChanged(),
            ) { ui, priv, error, unavailable ->
                ui.copy(
                    incognito = priv.manualIncognito,
                    playbackError = error?.let { "Playback failed. Select a track to retry." }
                        // BN-124: a restored row held on an unreachable root.
                        ?: if (unavailable) "Storage not available. Reconnect it, or press Play to skip." else null,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, NowPlayingUiState())

    fun setIncognito(on: Boolean) = privacy.setManualIncognito(on)

    fun play() = playbackController.play()
    fun pause() = playbackController.pause()
    /** [fromPracticeTransport]: the Practice tools are open, so a Play press may count in (R11-20). */
    fun togglePlayPause(fromPracticeTransport: Boolean = false) =
        playbackController.togglePlayPause(fromPracticeTransport)
    fun skipToNext() = playbackController.skipToNext()
    fun skipToPrevious() = playbackController.skipToPrevious()
    fun seekTo(positionMs: Long) = playbackController.seekTo(positionMs)
    fun toggleShuffle() = playbackController.toggleShuffle()
    fun setShuffleMode(mode: ShuffleMode) = playbackController.setShuffleMode(mode)
    fun cycleRepeat() = playbackController.cycleRepeat()

    val sleepRunning = sleepTimer.running
    val sleepRemainingMs = sleepTimer.remainingMs
    fun toggleSleepTimer() = sleepTimer.toggle()
    fun startSleepTimer(minutes: Int) = sleepTimer.start(minutes)
    fun cancelSleepTimer() = sleepTimer.cancel()
    
    fun setVariantMode(mode: VariantMode) = playbackController.setVariantMode(mode)

    private val _variantGap = MutableStateFlow<VariantGap?>(null)

    /** Set while the user is being told why the song has no instrumental or stems (BN-465). */
    val variantGap: StateFlow<VariantGap?> = _variantGap

    fun explainVariant(mode: VariantMode) {
        val song = uiState.value.currentSong ?: return
        viewModelScope.launch { _variantGap.value = variantGaps.explain(song, mode) }
    }

    fun dismissVariantGap() {
        _variantGap.value = null
    }

    /** Uses the picked file for the playing song and switches to it. */
    fun attachVariant(candidate: VariantCandidate) {
        val gap = _variantGap.value ?: return
        val song = uiState.value.currentSong ?: return
        viewModelScope.launch {
            if (variantGaps.attach(candidate, song.id)) {
                _variantGap.value = null
                setVariantMode(gap.mode)
            } else {
                _variantGap.value = gap.copy(reason = VariantGap.Reason.FOLDER_UNAVAILABLE)
            }
        }
    }

    fun rescanForVariants() {
        variantGaps.rescan()
        _variantGap.value = _variantGap.value?.copy(reason = VariantGap.Reason.SCANNING)
    }

    fun updateStemMix(stemName: String, rule: StemMixRule) {
        playbackController.updateStemMix(stemName, rule)
    }

    fun setMasterDb(masterDb: Float) {
        playbackController.setStemMasterDb(masterDb)
    }

    fun resetStemMix() {
        playbackController.resetStemMix()
    }

    fun setActiveStemProfile(id: Long?) {
        playbackController.setActiveStemProfile(id)
    }

    fun saveStemMix(songId: Long) {
        viewModelScope.launch {
            val state = uiState.value
            val mix = Json.encodeToString(state.currentMix)
            libraryRepository.saveMix(SavedMix(songId = songId, mix = mix, masterDb = state.masterDb))
        }
    }

    fun toggleFavorite() {
        val song = uiState.value.currentSong ?: return
        playbackController.toggleFavorite(song.id, song.favorite)
    }

    fun cycleRating(star: Int) {
        val song = uiState.value.currentSong ?: return
        viewModelScope.launch {
            libraryRepository.setRating(song.id, SongRating.cycle(song.rating, star))
        }
    }

    fun addLoop(songId: Long, name: String, startMs: Long, endMs: Long) {
        viewModelScope.launch {
            val count = LoopPlay.parseCount(
                settings.observeValue(SettingsKeys.DEFAULT_LOOP_COUNT).first(),
            )
            val id = practiceRepository.addLoop(songId, name, startMs, endMs, playCount = count)
            playbackController.setPracticeActiveLoop(songId, id)
        }
    }

    fun setLoopPlayCount(loopId: Long, playCount: Int) {
        val song = uiState.value.currentSong ?: return
        viewModelScope.launch { practiceRepository.setLoopPlayCount(song.id, loopId, playCount) }
    }

    fun setLoopColor(loopId: Long, colorArgb: Int) {
        val song = uiState.value.currentSong ?: return
        viewModelScope.launch { practiceRepository.setLoopColor(song.id, loopId, colorArgb) }
    }

    fun setMarkerColor(markerId: Long, colorArgb: Int) {
        val song = uiState.value.currentSong ?: return
        viewModelScope.launch { practiceRepository.setMarkerColor(song.id, markerId, colorArgb) }
    }

    fun renameLoop(loopId: Long, name: String) {
        val song = uiState.value.currentSong ?: return
        viewModelScope.launch { practiceRepository.setLoopName(song.id, loopId, name) }
    }

    fun renameMarker(markerId: Long, label: String) {
        val song = uiState.value.currentSong ?: return
        viewModelScope.launch { practiceRepository.setMarkerLabel(song.id, markerId, label) }
    }

    fun addLoopHere() {
        if (pendingLoopA.value != null && pendingLoopB.value != null) {
            savePendingLoop()
            return
        }
        val state = uiState.value
        val song = state.currentSong ?: return
        val (start, end) = LoopEdit.normalize(
            state.positionMs,
            state.positionMs + 8_000L,
            state.durationMs,
        )
        addLoop(song.id, "Loop ${state.loops.size + 1}", start, end)
    }

    fun markLoopA() {
        val state = uiState.value
        val song = state.currentSong ?: return
        val pos = state.positionMs
        val active = state.loops.firstOrNull { it.id == state.practiceState?.activeLoopId }
        if (active != null) {
            viewModelScope.launch { applyLoopEnds(song.id, pos, active.endMs) }
        } else {
            pendingLoopA.value = pos
            if (pendingLoopB.value != null) savePendingLoop()
        }
    }

    fun markLoopB() {
        val state = uiState.value
        val song = state.currentSong ?: return
        val pos = state.positionMs
        val active = state.loops.firstOrNull { it.id == state.practiceState?.activeLoopId }
        if (active != null) {
            viewModelScope.launch { applyLoopEnds(song.id, active.startMs, pos) }
        } else {
            pendingLoopB.value = pos
            if (pendingLoopA.value != null) savePendingLoop()
        }
    }

    fun savePendingLoop() {
        val state = uiState.value
        val song = state.currentSong ?: return
        val a = pendingLoopA.value ?: return
        val b = pendingLoopB.value ?: return
        val (start, end) = LoopEdit.normalize(a, b, state.durationMs)
        addLoop(song.id, "Loop ${state.loops.size + 1}", start, end)
        pendingLoopA.value = null
        pendingLoopB.value = null
    }

    fun nudgeLoop(handle: LoopEdit.Handle, direction: Int) {
        val state = uiState.value
        val song = state.currentSong ?: return
        viewModelScope.launch {
            val step = settings.observeValue(SettingsKeys.LOOP_NUDGE_STEP).first().toLongOrNull()
                ?: LoopEdit.DEFAULT_NUDGE_MS
            val delta = step * direction
            val active = state.loops.firstOrNull { it.id == state.practiceState?.activeLoopId }
            val start0 = active?.startMs ?: pendingLoopA.value ?: return@launch
            val end0 = active?.endMs ?: pendingLoopB.value ?: return@launch
            val (start, end) = LoopEdit.nudge(start0, end0, handle, delta, state.durationMs)
            if (active != null) {
                practiceRepository.updateLoop(song.id, active.id, active.name, start, end, active.speedPct)
            } else {
                pendingLoopA.value = start
                pendingLoopB.value = end
            }
        }
    }

    fun moveLoopHandle(handle: LoopEdit.Handle, ms: Long) {
        val state = uiState.value
        val song = state.currentSong ?: return
        viewModelScope.launch {
            val active = state.loops.firstOrNull { it.id == state.practiceState?.activeLoopId }
            val a = if (handle == LoopEdit.Handle.A) ms else (active?.startMs ?: pendingLoopA.value ?: ms)
            val b = if (handle == LoopEdit.Handle.B) ms else (active?.endMs ?: pendingLoopB.value ?: ms)
            applyLoopEnds(song.id, a, b)
            if (active == null) {
                if (handle == LoopEdit.Handle.A) pendingLoopA.value = ms else pendingLoopB.value = ms
            }
        }
    }

    fun addMarkerHere() {
        val state = uiState.value
        val song = state.currentSong ?: return
        val n = state.markers.size + 1
        addMarkerAtCurrentPosition(song.id, "Mark $n", state.positionMs)
    }

    private suspend fun applyLoopEnds(songId: Long, a: Long?, b: Long?) {
        if (a == null || b == null) return
        val duration = uiState.value.durationMs
        val (start, end) = LoopEdit.normalize(a, b, duration)
        val active = uiState.value.loops.firstOrNull { it.id == uiState.value.practiceState?.activeLoopId }
        if (active != null) {
            practiceRepository.updateLoop(songId, active.id, active.name, start, end, active.speedPct)
        }
    }

    fun removeLoop(songId: Long, loopId: Long) {
        viewModelScope.launch {
            val wasActive = uiState.value.practiceState?.activeLoopId == loopId
            practiceRepository.removeLoop(songId, loopId)
            if (wasActive) playbackController.setPracticeActiveLoop(songId, null)
        }
    }

    fun toggleActiveLoop(songId: Long, loopId: Long, currentlyActive: Boolean) {
        playbackController.setPracticeActiveLoop(songId, if (currentlyActive) null else loopId)
    }

    fun clearPractice() {
        val song = uiState.value.currentSong ?: return
        playbackController.clearPractice(song.id)
    }

    fun addMarkerAtCurrentPosition(songId: Long, label: String, positionMs: Long) {
        viewModelScope.launch { practiceRepository.addMarker(songId, label, positionMs) }
    }

    fun removeMarker(songId: Long, markerId: Long) {
        viewModelScope.launch { practiceRepository.removeMarker(songId, markerId) }
    }

    fun setSpeed(songId: Long, speedPct: Int) {
        playbackController.setPracticeSpeed(songId, speedPct)
    }

    fun setPitch(songId: Long, semitones: Int) {
        playbackController.setPracticePitch(songId, semitones, cents = 0)
    }

    fun setFormantPreserve(songId: Long, preserve: Boolean) {
        playbackController.setPracticeFormant(songId, preserve)
    }

    fun startSpeedTrainer(config: SpeedTrainer.Config) {
        playbackController.startSpeedTrainer(config)
    }

    fun stopSpeedTrainer() {
        playbackController.stopSpeedTrainer()
    }

    fun saveSpeedTrainerDefaults(config: SpeedTrainer.Config) {
        playbackController.saveSpeedTrainerDefaults(config)
    }

    fun jumpBack() = playbackController.jumpBack()

    fun tapTempo() = playbackController.tapTempo()

    /**
     * R18.4-10 queue peek: the next rows after the current one (as the phone sees them, private
     * rows hidden by the presentation layer).
     */
    val upNext: StateFlow<List<Song>> = presentation.phone
        .map { session ->
            val index = session.queue.indexOfFirst { it.queueItem.id == session.currentEntry?.queueItem?.id }
            session.queue.drop(index + 1).take(UP_NEXT_PEEK).map { it.song }
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setTrim(songId: Long, trimDb: Float) = playbackController.setPracticeTrim(songId, trimDb)

    fun setChannelIso(songId: Long, iso: Int) = playbackController.setPracticeChannelIso(songId, iso)

    fun setMetronomeOn(songId: Long, on: Boolean) = playbackController.setPracticeMetronome(songId, on)

    fun setNotes(songId: Long, notes: String) = playbackController.setPracticeNotes(songId, notes)

    fun fetchLyrics() {
        val song = uiState.value.currentSong ?: return
        viewModelScope.launch { lyricsRepository.fetch(song) }
    }

    fun nudgeLyricsOffset(deltaMs: Long) {
        val song = uiState.value.currentSong ?: return
        val current = uiState.value.lyrics.lyrics?.offsetMs ?: 0L
        viewModelScope.launch { lyricsRepository.setOffset(song.id, current + deltaMs) }
    }

    fun seekToLyricLine(startMs: Long) {
        val offset = uiState.value.lyrics.lyrics?.offsetMs ?: 0L
        seekTo((startMs - offset).coerceAtLeast(0L))
    }

    private fun PlaybackSession.toUiState(
        variantMode: VariantMode,
        hasInstrumental: Boolean,
        hasStems: Boolean,
        stemSet: StemSet?,
        stems: List<Stem>,
        stemRegistry: List<StemRegistryEntry>,
        currentMix: Map<String, StemMixRule>,
        masterDb: Float,
        stemProfiles: List<StemProfile>,
        activeProfileId: Long?,
        stemsAltered: Boolean,
        loops: List<PracticeLoop>,
        markers: List<PracticeMarker>,
        practiceState: PracticeState?,
        speedTrainer: SpeedTrainerSnapshot,
        waveform: WaveformView,
        pendingLoopA: Long? = null,
        pendingLoopB: Long? = null,
    ) = NowPlayingUiState(
        currentSong = currentSong,
        isPlaying = isPlaying,
        positionMs = positionMs,
        durationMs = durationMs,
        variantMode = variantMode,
        hasInstrumental = hasInstrumental,
        hasStems = hasStems,
        stemSet = stemSet,
        stems = stems,
        stemRegistry = stemRegistry,
        currentMix = currentMix,
        masterDb = masterDb,
        stemProfiles = stemProfiles,
        activeProfileId = activeProfileId,
        stemsAltered = stemsAltered,
        loops = loops,
        markers = markers,
        practiceState = practiceState,
        speedTrainer = speedTrainer,
        waveform = waveform,
        pendingLoopA = pendingLoopA,
        pendingLoopB = pendingLoopB,
        shuffleMode = playbackState.shuffleMode,
        repeatMode = playbackState.repeatMode,
        playingFrom = PlaybackContext.playingFromLabel(
            playbackState.contextType,
            playbackState.contextId.orEmpty(),
            currentSong?.album,
        ),
        contextTab = PlaybackContext.libraryTab(playbackState.contextType),
    )

    private data class LibrarySubState(
        val hasInstrumental: Boolean,
        val stemSet: StemSet?,
        val stems: List<Stem>,
        val stemRegistry: List<StemRegistryEntry>,
        val currentMix: Map<String, StemMixRule>,
        val masterDb: Float,
        val stemProfiles: List<StemProfile>,
        val activeProfileId: Long?,
        val stemsAltered: Boolean,
    )

    private data class SongExtras(
        val lib: LibrarySubState,
        val practice: PracticeSubState,
        val trainer: SpeedTrainerSnapshot,
        val wave: WaveformView,
        val pending: Pair<Long?, Long?>,
    )

    private data class PracticeSubState(
        val loops: List<PracticeLoop>,
        val markers: List<PracticeMarker>,
        val state: PracticeState?
    )


    private data class TechPrefs(
        val show: Boolean,
        val outBits: Int?,
        val outHz: Int?,
        val eq: Boolean,
        val rg: Boolean,
    )

    private data class LyricsPrefs(
        val button: Boolean,
        val fontSp: Int,
        val highlight: Boolean,
        val tapToSeek: Boolean,
    )
}
