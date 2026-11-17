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
    /** Callback count, maximum duration ns, underrun blocks, forbidden work calls. */
    fun callbackDiagnostics(): LongArray = nativeCallbackDiagnostics()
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
            tempoRatio = config.tempoRatio,
            pitchSemitones = config.pitchSemitones,
            pitchCents = config.pitchCents,
            formantPreserve = config.formantPreserve,
        )
    }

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

    private external fun nativeGetVersion(): String
    private external fun nativePrepare(uri: String, durationMs: Long, startPositionMs: Long)
    private external fun nativePrepareFd(fd: Int, uri: String, durationMs: Long, startPositionMs: Long): Boolean
    private external fun nativePrepareNextFd(fd: Int, uri: String, durationMs: Long, startPositionMs: Long): Boolean
    private external fun nativeBeginTransition(crossfadeMs: Long)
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
        tempoRatio: Float,
        pitchSemitones: Float,
        pitchCents: Float,
        formantPreserve: Boolean,
    )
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
    // Time-stretch / pitch (§8.5)
    /** Playback speed 0.25…2.0 (1.0 = normal). */
    val tempoRatio: Float = 1f,
    val pitchSemitones: Float = 0f,
    val pitchCents: Float = 0f,
    val formantPreserve: Boolean = true,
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
