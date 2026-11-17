package dev.trackforge.player.engine.audio

/**
 * Kotlin surface over libtrackforge_engine.so (§B/§C). Loading the library here
 * keeps the JNI boundary in one place; features never touch System.loadLibrary.
 *
 * M1/M3: transport + Oboe + decode lanes (gapless + N stems) + soxr + DSP bus
 * (trim → RG → stretch → EQ → reverb → spatial → limiter → dither).
 */
object NativeEngine {

    init {
        // LGPL deps are optional DT_NEEDED of the engine; load them first when present
        // so the dynamic linker resolves symbols on all OEMs.
        try {
            System.loadLibrary("ffmpeg")
        } catch (_: UnsatisfiedLinkError) {
            // Prebuilts missing for this ABI — WAV interim path only.
        }
        try {
            System.loadLibrary("soxr")
        } catch (_: UnsatisfiedLinkError) {
            // Prebuilts missing — linear rate-match fallback.
        }
        System.loadLibrary("trackforge_engine")
    }

    fun version(): String = nativeGetVersion()

    fun prepare(uri: String, durationMs: Long, startPositionMs: Long = 0L) {
        nativePrepare(uri, durationMs, startPositionMs)
    }

    /**
     * Borrows the seekable FD during this call. Native owns a duplicate; caller closes its FD.
     */
    fun prepareFd(fd: Int, uri: String, durationMs: Long, startPositionMs: Long = 0L): Boolean {
        return nativePrepareFd(fd, uri, durationMs, startPositionMs)
    }

    fun play() = nativePlay()
    fun pause() = nativePause()
    fun seekTo(positionMs: Long) = nativeSeek(positionMs)
    fun release() = nativeRelease()

    fun positionMs(): Long = nativeGetPositionMs()
    fun durationMs(): Long = nativeGetDurationMs()
    fun preparedUri(): String = nativeGetPreparedUri() ?: ""
    fun isPlaying(): Boolean = nativeIsPlaying()
    fun isEnded(): Boolean = nativeIsEnded()
    /** Callback count, maximum duration ns, underrun blocks, forbidden work calls, holds at a gapless join (R8.3-05). */
    fun callbackDiagnostics(): LongArray = nativeCallbackDiagnostics()

    /**
     * §8.1 [R8.1-07] / §12 [R12-04] spectrum tap (BN-213). While enabled, the audio callback copies
     * the bus signal (post EQ/reverb/spatial, pre limiter) into a lock-free ring; disabled, it costs
     * one atomic load. Enable only while the overlay is visible (§8.9).
     */
    fun setSpectrumEnabled(enabled: Boolean) = nativeSetSpectrumEnabled(enabled)

    /**
     * Off the audio thread: FFT of the newest 2048 tapped samples, reduced to `out.size` bands in
     * dBFS, log-spaced from [minHz] to [maxHz]. False while no full window has been tapped.
     */
    fun readSpectrum(out: FloatArray, minHz: Float, maxHz: Float): Boolean = nativeReadSpectrum(out, minHz, maxHz)
    private external fun nativeSetSpectrumEnabled(enabled: Boolean)
    private external fun nativeReadSpectrum(out: FloatArray, minHz: Float, maxHz: Float): Boolean
    private external fun nativeCallbackDiagnostics(): LongArray
    fun failureCode(): Int = nativeFailureCode()
    fun isBuffering(): Boolean = nativeIsBuffering()
    private external fun nativeFailureCode(): Int
    private external fun nativeIsBuffering(): Boolean

    /**
     * Pre-open the next track (gapless / crossfade). Borrows [fd] during this call.
     */
    fun prepareNextFd(fd: Int, uri: String, durationMs: Long, startPositionMs: Long = 0L): Boolean {
        return nativePrepareNextFd(fd, uri, durationMs, startPositionMs)
    }

    /**
     * Arm transition into the prepared next lane.
     * [crossfadeMs] 0 = gapless cut at current EOS; >0 = equal-power fade starting now.
     */
    fun beginTransition(crossfadeMs: Long) = nativeBeginTransition(crossfadeMs)

    /**
     * Manual skip with a 0 ms crossfade: promote the prepared next lane now, whatever the
     * current position (hard-skip discontinuity, §8.10). Raises [transitionComplete].
     * Returns false when no healthy next lane is prepared — callers then hard-prepare.
     */
    fun promoteNextNow(): Boolean = nativePromoteNextNow()

    /**
     * §19.4 / §8.6 output configuration (performance mode, bit depth, buffer size,
     * resampler quality, resolved forced rate and the routed sink's rates). Stream-shape
     * changes are adopted at the next prepare or start from pause, never mid-play (BN-036).
     */
    fun configureOutput(config: OutputConfig) = nativeConfigureOutput(
        config.performanceMode.ordinal,
        config.bitDepth,
        config.bufferFrames,
        config.resamplerQuality.ordinal,
        config.forcedRateHz,
        config.supportedRates.toIntArray(),
    )

    /** Negotiated stream parameters for the tech readout (R8.6-10). */
    fun outputInfo(): OutputStreamInfo = OutputStreamInfo.fromNative(nativeOutputInfo())

    /**
     * True once after the output route was lost: the stream disconnected and the engine
     * rebuilt it with the current policy. The host should re-resolve the output profile.
     */
    fun takeRouteLost(): Boolean = nativeTakeRouteLost()

    /**
     * Sample-accurate end of the current play window (cue end / play-window end), in
     * source-time ms. The lane drains exactly there, so a gapless join is exact. ≤0 clears.
     */
    fun setWindowEnd(endMs: Long) = nativeSetWindowEnd(endMs, false)

    /** Window end for the pre-opened next lane(s). ≤0 clears. */
    fun setNextWindowEnd(endMs: Long) = nativeSetWindowEnd(endMs, true)

    fun cancelNext() = nativeCancelNext()
    fun hasNextPrepared(): Boolean = nativeHasNextPrepared()
    fun nextUri(): String = nativeGetNextUri() ?: ""
    fun transitionComplete(): Boolean = nativeTransitionComplete()
    fun clearTransitionComplete() = nativeClearTransitionComplete()

    /** §21.3 null-test entry: unity DSP must be bit-exact for the given float buffer. */
    fun dspUnityIsBitExact(samples: FloatArray): Boolean = nativeDspUnityIsBitExact(samples)

    fun dspIsUnity(): Boolean = nativeDspIsUnity()

    /**
     * Push a DSP parameter snapshot into the native bus (applied at the next buffer).
     * [eqBands] is null or a list of up to 16 bands.
     */
    fun configureDsp(config: DspConfig) {
        val packed = if (config.eqBands.isEmpty()) {
            null
        } else {
            FloatArray(config.eqBands.size * 6).also { arr ->
                config.eqBands.forEachIndexed { i, b ->
                    val o = i * 6
                    arr[o] = b.type.ordinal.toFloat()
                    arr[o + 1] = b.freqHz
                    arr[o + 2] = b.gainDb
                    arr[o + 3] = b.q
                    arr[o + 4] = if (b.enabled) 1f else 0f
                    arr[o + 5] = 0f
                }
            }
        }
        nativeConfigureDsp(
            trimDb = config.trimDb,
            rgGainDb = config.rgGainDb,
            rgPeak = config.rgPeak,
            rgPreampDb = config.rgPreampDb,
            clipProtection = config.clipProtection,
            eqEnabled = config.eqEnabled,
            eqPreampDb = config.eqPreampDb,
            eqBandsPacked = packed,
            eqBandCount = config.eqBands.size,
            limiterOn = config.limiterOn,
            limiterCeilingDb = config.limiterCeilingDb,
            ditherOn = config.ditherOn,
            outputBitDepth = config.outputBitDepth,
            masterVolume = config.masterVolume,
            sampleRate = config.sampleRate,
            balance = config.balance,
            width = config.width,
            mono = config.mono,
            reverbEnabled = config.reverbEnabled,
            reverbDecaySec = config.reverbDecaySec,
            reverbPreDelayMs = config.reverbPreDelayMs,
            reverbDamping = config.reverbDamping,
            reverbDiffusion = config.reverbDiffusion,
            reverbWet = config.reverbWet,
            reverbDry = config.reverbDry,
            reverbWetLowCutHz = config.reverbWetLowCutHz,
            reverbSize = config.reverbSize,
            reverbDampingHz = config.reverbDampingHz,
            tempoRatio = config.tempoRatio,
            pitchSemitones = config.pitchSemitones,
            pitchCents = config.pitchCents,
            formantPreserve = config.formantPreserve,
            eqSwapGen = config.eqSwapGen,
        )
    }

    /**
     * §8.1 dual front end: the next song's per-track parameters (trim, ReplayGain,
     * clip protection, tempo/pitch) for its own front end. Call after a successful
     * [prepareNextFd] / [prepareIncomingStems]; the crossfade then runs each song
     * at its own gain and tempo, and a gapless join steps them at the boundary.
     * Shared-chain fields of [config] (EQ, reverb, spatial, limiter, dither) are ignored.
     */
    fun configureNextDsp(config: DspConfig) = nativeConfigureNextDsp(
        trimDb = config.trimDb,
        rgGainDb = config.rgGainDb,
        rgPeak = config.rgPeak,
        rgPreampDb = config.rgPreampDb,
        clipProtection = config.clipProtection,
        limiterOn = config.limiterOn,
        tempoRatio = config.tempoRatio,
        pitchSemitones = config.pitchSemitones,
        pitchCents = config.pitchCents,
        formantPreserve = config.formantPreserve,
    )

    /**
     * §9 queue transition into the pre-opened incoming stem set. [crossfadeMs] > 0
     * crossfades now; 0 joins gaplessly at the end of the current graph. Raises
     * [transitionComplete], unlike [beginVariantSwap].
     */
    fun beginStemTransition(crossfadeMs: Long) = nativeBeginStemTransition(crossfadeMs)

    /**
     * Rebuild the Oboe output stream (route change). [sampleRateOverrideHz] 0 = match-source /
     * keep current desired rate from the primary lane.
     */
    fun rebuildStream(sampleRateOverrideHz: Int, resumePlaying: Boolean, resumePositionMs: Long) {
        nativeRebuildStream(sampleRateOverrideHz, resumePlaying, resumePositionMs)
    }

    /**
     * Open N stem lanes in sample-sync (§8.4). Borrows each fd during this call.
     * [logicalUri] is the host identity used for prepared-URI matching.
     */
    fun prepareStems(
        fds: IntArray,
        uris: Array<String>,
        durationsMs: LongArray,
        startPositionMs: Long,
        logicalUri: String,
    ): Boolean {
        return nativePrepareStems(fds, uris, durationsMs, startPositionMs, logicalUri)
    }

    /**
     * Pre-open stem lanes for a same-song variant swap. Does not stop the current graph.
     * Borrows each fd during this call.
     */
    fun prepareIncomingStems(
        fds: IntArray,
        uris: Array<String>,
        durationsMs: LongArray,
        startPositionMs: Long,
        logicalUri: String,
    ): Boolean {
        return nativePrepareIncomingStems(fds, uris, durationsMs, startPositionMs, logicalUri)
    }

    /** Equal-power swap into the pre-opened next/incoming graph at the current source-time. */
    fun beginVariantSwap(crossfadeMs: Long) = nativeBeginVariantSwap(crossfadeMs)

    /** Per-lane linear gains (0 = mute). Applied at the next buffer. */
    fun setStemGains(linearGains: FloatArray) = nativeSetStemGains(linearGains)

    fun stemCount(): Int = nativeStemCount()
    fun incomingStemCount(): Int = nativeIncomingStemCount()

    fun setPracticeOverlay(
        channelIso: Int,
        metronomeOn: Boolean,
        bpm: Float,
        timeSigNum: Int,
        timeSigDen: Int,
        downbeatOffsetMs: Long,
        metronomeGain: Float,
        countInBeats: Int,
    ) = nativeSetPracticeOverlay(
        channelIso,
        metronomeOn,
        bpm,
        timeSigNum,
        timeSigDen,
        downbeatOffsetMs,
        metronomeGain,
        countInBeats,
    )

    fun countInActive(): Boolean = nativeCountInActive()

    /**
     * §8.7 A-B loop in source-time ms. Wrap is sample-accurate with a 5 ms
     * internal equal-power crossfade. [endMs] <= [startMs] clears.
     */
    fun setLoop(startMs: Long, endMs: Long) = nativeSetLoop(startMs, endMs)
    fun clearLoop() = nativeClearLoop()
    fun loopWrapCount(): Long = nativeLoopWrapCount()

    /**
     * §8.3b [R8.3b-01] typed transport events (BN-232): drains up to `out.size / EVENT_FIELDS`
     * events, oldest first, [EVENT_FIELDS] longs each (seq, type, frame, presentationNs, token,
     * arg0, arg1, arg2; see `transport_events.h`). Returns how many were written. Call from
     * one transport thread only.
     */
    fun drainEvents(out: LongArray): Int = nativeDrainEvents(out)

    /** Item token the engine gave the current item at prepare (TrackBoundary carries the next one's). */
    fun currentItemToken(): Long = nativeCurrentItemToken()

    /** Item token of the pre-opened next item, 0 when none. */
    fun nextItemToken(): Long = nativeNextItemToken()

    const val EVENT_FIELDS = 8

    private external fun nativeDrainEvents(out: LongArray): Int
    private external fun nativeCurrentItemToken(): Long
    private external fun nativeNextItemToken(): Long

    private external fun nativeGetVersion(): String
    private external fun nativePrepare(uri: String, durationMs: Long, startPositionMs: Long)
    private external fun nativePrepareFd(fd: Int, uri: String, durationMs: Long, startPositionMs: Long): Boolean
    private external fun nativePrepareNextFd(fd: Int, uri: String, durationMs: Long, startPositionMs: Long): Boolean
    private external fun nativeBeginTransition(crossfadeMs: Long)
    private external fun nativePromoteNextNow(): Boolean
    private external fun nativeConfigureOutput(
        perfMode: Int,
        bitDepth: Int,
        bufferFrames: Int,
        resamplerQuality: Int,
        forcedRateHz: Int,
        supportedRates: IntArray,
    )
    private external fun nativeOutputInfo(): IntArray
    private external fun nativeTakeRouteLost(): Boolean
    private external fun nativeSetWindowEnd(endMs: Long, nextLane: Boolean)
    private external fun nativeCancelNext()
    private external fun nativeHasNextPrepared(): Boolean
    private external fun nativeGetNextUri(): String?
    private external fun nativeTransitionComplete(): Boolean
    private external fun nativeClearTransitionComplete()
    private external fun nativePlay()
    private external fun nativePause()
    private external fun nativeSeek(positionMs: Long)
    private external fun nativeRelease()
    private external fun nativeGetPositionMs(): Long
    private external fun nativeGetDurationMs(): Long
    private external fun nativeGetPreparedUri(): String?
    private external fun nativeIsPlaying(): Boolean
    private external fun nativeIsEnded(): Boolean
    private external fun nativeDspUnityIsBitExact(samples: FloatArray): Boolean
    private external fun nativeDspIsUnity(): Boolean
    private external fun nativeConfigureDsp(
        trimDb: Float,
        rgGainDb: Float,
        rgPeak: Float,
        rgPreampDb: Float,
        clipProtection: Boolean,
        eqEnabled: Boolean,
        eqPreampDb: Float,
        eqBandsPacked: FloatArray?,
        eqBandCount: Int,
        limiterOn: Boolean,
        limiterCeilingDb: Float,
        ditherOn: Boolean,
        outputBitDepth: Int,
        masterVolume: Float,
        sampleRate: Int,
        balance: Float,
        width: Float,
        mono: Boolean,
        reverbEnabled: Boolean,
        reverbDecaySec: Float,
        reverbPreDelayMs: Float,
        reverbDamping: Float,
        reverbDiffusion: Float,
        reverbWet: Float,
        reverbDry: Float,
        reverbWetLowCutHz: Float,
        reverbSize: Float,
        reverbDampingHz: Float,
        tempoRatio: Float,
        pitchSemitones: Float,
        pitchCents: Float,
        formantPreserve: Boolean,
        eqSwapGen: Int,
    )
    private external fun nativeConfigureNextDsp(
        trimDb: Float,
        rgGainDb: Float,
        rgPeak: Float,
        rgPreampDb: Float,
        clipProtection: Boolean,
        limiterOn: Boolean,
        tempoRatio: Float,
        pitchSemitones: Float,
        pitchCents: Float,
        formantPreserve: Boolean,
    )
    private external fun nativeBeginStemTransition(crossfadeMs: Long)
    private external fun nativeRebuildStream(
        sampleRateOverrideHz: Int,
        resumePlaying: Boolean,
        resumePositionMs: Long,
    )
    private external fun nativePrepareStems(
        fds: IntArray,
        uris: Array<String>,
        durationsMs: LongArray,
        startPositionMs: Long,
        logicalUri: String,
    ): Boolean
    private external fun nativePrepareIncomingStems(
        fds: IntArray,
        uris: Array<String>,
        durationsMs: LongArray,
        startPositionMs: Long,
        logicalUri: String,
    ): Boolean
    private external fun nativeBeginVariantSwap(crossfadeMs: Long)
    private external fun nativeSetStemGains(linearGains: FloatArray)
    private external fun nativeStemCount(): Int
    private external fun nativeIncomingStemCount(): Int
    private external fun nativeSetPracticeOverlay(
        channelIso: Int,
        metronomeOn: Boolean,
        bpm: Float,
        timeSigNum: Int,
        timeSigDen: Int,
        downbeatOffsetMs: Long,
        metronomeGain: Float,
        countInBeats: Int,
    )
    private external fun nativeCountInActive(): Boolean
    private external fun nativeSetLoop(startMs: Long, endMs: Long)
    private external fun nativeClearLoop()
    private external fun nativeLoopWrapCount(): Long
}

/** §19.4 AAudio performance mode (ordinal = native value). */
enum class PerformanceMode {
    /** PowerSaving normally; LowLatency while the metronome/count-in is active (R8.6-02). */
    Auto,
    LowLatency,
    PowerSaving,
    ;

    companion object {
        fun fromSetting(raw: String?): PerformanceMode = when (raw) {
            "low_latency" -> LowLatency
            "power_saving" -> PowerSaving
            else -> Auto
        }
    }
}

/** §19.4 resampler quality = soxr LQ/HQ/VHQ (R8.6-08). Ordinal = native value. */
enum class ResamplerQuality {
    Fast,
    Balanced,
    Audiophile,
    ;

    companion object {
        fun fromSetting(raw: String?): ResamplerQuality = when (raw) {
            "fast" -> Fast
            "audiophile" -> Audiophile
            else -> Balanced
        }
    }
}

/** Mirrors native `OutputConfig` (§8.6 output policy) for JNI. */
data class OutputConfig(
    val performanceMode: PerformanceMode = PerformanceMode.Auto,
    /** 0 = auto (float32), 16, 24 (integer, API 31+), 32 = 32-bit float (BN-032). */
    val bitDepth: Int = 0,
    /**
     * 0 = auto (2× burst in low-latency mode, framework default otherwise); > 0 frames; < 0 = that
     * many bursts, resolved natively at stream open (§19.4 Buffer size, BN-263).
     */
    val bufferFrames: Int = 0,
    val resamplerQuality: ResamplerQuality = ResamplerQuality.Balanced,
    /** Resolved forced rate: profile override > global forced rate (R8.6-05). 0 = match source. */
    val forcedRateHz: Int = 0,
    /** Rates the routed sink lists (AudioDeviceInfo.getSampleRates); empty = any. */
    val supportedRates: List<Int> = emptyList(),
) {
    companion object {
        /**
         * Map the §19.4 settings values (`audio.aaudioPerfMode`, `audio.bitDepth`,
         * `audio.bufferSize`, `audio.resamplerQuality`) onto an engine config.
         * [bufferSize] accepts "auto", "<n>x" (n bursts, the §19.4 options 1x/2x/4x/8x → -n)
         * or a frame count.
         */
        fun fromSettings(
            performanceMode: String?,
            bitDepth: String?,
            bufferSize: String?,
            resamplerQuality: String?,
            forcedRateHz: Int = 0,
            supportedRates: List<Int> = emptyList(),
        ): OutputConfig = OutputConfig(
            performanceMode = PerformanceMode.fromSetting(performanceMode),
            bitDepth = when (bitDepth) {
                "16" -> 16
                "24" -> 24
                "32f", "32" -> 32
                else -> 0
            },
            bufferFrames = bufferFrames(bufferSize),
            resamplerQuality = ResamplerQuality.fromSetting(resamplerQuality),
            forcedRateHz = forcedRateHz.coerceAtLeast(0),
            supportedRates = supportedRates.filter { it > 0 }.distinct().take(16),
        )
    }
}

/** §19.4 Buffer size → [OutputConfig.bufferFrames]: n bursts as -n, frames as is, else auto. */
private fun bufferFrames(raw: String?): Int {
    val value = raw?.trim().orEmpty()
    if (value.endsWith("x")) return -(value.dropLast(1).toIntOrNull()?.coerceIn(1, 64) ?: return 0)
    return value.toIntOrNull()?.coerceIn(0, 16384) ?: 0
}

/** Negotiated output stream parameters (R8.6-10 tech readout). */
data class OutputStreamInfo(
    val sampleRate: Int = 0,
    /** Delivered integer bits (16/24/32), or 0 for float32. */
    val integerBits: Int = 0,
    val framesPerBurst: Int = 0,
    val bufferFrames: Int = 0,
    val bufferCapacityFrames: Int = 0,
    val performanceMode: PerformanceMode? = null,
) {
    /** Short format label, e.g. "float32" or "PCM 24-bit". */
    val formatLabel: String
        get() = if (integerBits > 0) "PCM $integerBits-bit" else "float32"

    companion object {
        fun fromNative(values: IntArray?): OutputStreamInfo {
            if (values == null || values.size < 6) return OutputStreamInfo()
            return OutputStreamInfo(
                sampleRate = values[0],
                integerBits = values[1],
                framesPerBurst = values[2],
                bufferFrames = values[3],
                bufferCapacityFrames = values[4],
                performanceMode = when (values[5]) {
                    1 -> PerformanceMode.LowLatency
                    2 -> PerformanceMode.PowerSaving
                    else -> null
                },
            )
        }
    }
}

/** Mirrors native [DspParams] for JNI. */
data class DspConfig(
    val trimDb: Float = 0f,
    val rgGainDb: Float = 0f,
    /** Linear peak for clip protection; 0 (or less) = unknown, the limiter then guards (R8.8-03). */
    val rgPeak: Float = 0f,
    val rgPreampDb: Float = 0f,
    val clipProtection: Boolean = true,
    val eqEnabled: Boolean = false,
    val eqPreampDb: Float = 0f,
    val eqBands: List<EqBand> = emptyList(),
    val limiterOn: Boolean = true,
    val limiterCeilingDb: Float = -0.5f,
    val ditherOn: Boolean = true,
    /** 16 enables TPDF; 0/24/32 leave float path undithered. */
    val outputBitDepth: Int = 0,
    val masterVolume: Float = 1f,
    val sampleRate: Int = 48000,
    /** Output-profile spatial: -1…+1. */
    val balance: Float = 0f,
    /** Stereo width: 0 = mono mid, 1 = normal, 2 = wide. */
    val width: Float = 1f,
    val mono: Boolean = false,
    // Plate reverb (§8.1 / §12)
    val reverbEnabled: Boolean = false,
    val reverbDecaySec: Float = 1.5f,
    val reverbPreDelayMs: Float = 20f,
    val reverbDamping: Float = 0.5f,
    val reverbDiffusion: Float = 0.7f,
    val reverbWet: Float = 0.25f,
    val reverbDry: Float = 1f,
    val reverbWetLowCutHz: Float = 80f,
    /** Dattorro plate size 0.3–1.5 (§12); scales every diffuser and tank length. */
    val reverbSize: Float = 1f,
    /** Tank HF cutoff 1–20 kHz (§12); 0 = derive from the legacy 0–1 [reverbDamping]. */
    val reverbDampingHz: Float = 0f,
    // Time-stretch / pitch (§8.5)
    /** Playback speed 0.25…2.0 (1.0 = normal). */
    val tempoRatio: Float = 1f,
    val pitchSemitones: Float = 0f,
    val pitchCents: Float = 0f,
    val formantPreserve: Boolean = true,
    /**
     * R12-15: bump for an A/B, preset or profile swap, EQ on/off, band add/remove or
     * band type change. A changed value crossfades the old and new EQ chains over
     * 20 ms; an unchanged one ramps coefficients (drags, numeric edits).
     */
    val eqSwapGen: Int = 0,
)

data class EqBand(
    val type: EqBandType = EqBandType.Peak,
    val freqHz: Float = 1000f,
    val gainDb: Float = 0f,
    val q: Float = 1f,
    val enabled: Boolean = false,
)

enum class EqBandType {
    Peak,
    LowShelf,
    HighShelf,
    LowPass,
    HighPass,
    Notch,
    Bypass,
}
