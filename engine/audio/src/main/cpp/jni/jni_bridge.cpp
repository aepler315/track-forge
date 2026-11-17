#include <jni.h>

#include <cstdint>
#include <mutex>
#include <string>
#include <vector>

#include "trackforge_engine.h"
#include "realtime_handoff.h"

extern "C" {

JNIEXPORT jstring JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeGetVersion(
    JNIEnv* env, jobject /* this */) {
    return env->NewStringUTF(trackforge::EngineVersion());
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativePrepare(
    JNIEnv* env, jobject /* this */, jstring uri, jlong durationMs, jlong startPositionMs) {
    const char* chars = env->GetStringUTFChars(uri, nullptr);
    trackforge::Engine::Instance().Prepare(chars, static_cast<int64_t>(durationMs),
                                           static_cast<int64_t>(startPositionMs));
    env->ReleaseStringUTFChars(uri, chars);
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativePrepareFd(
    JNIEnv* env, jobject /* this */, jint fd, jstring uri, jlong durationMs, jlong startPositionMs) {
    const char* chars = uri != nullptr ? env->GetStringUTFChars(uri, nullptr) : nullptr;
    // Caller retains fd ownership; Engine duplicates only after JNI marshalling.
    const bool opened = trackforge::Engine::Instance().PrepareFd(
        static_cast<int>(fd),
        chars,
        static_cast<int64_t>(durationMs),
        static_cast<int64_t>(startPositionMs));
    if (chars != nullptr) {
        env->ReleaseStringUTFChars(uri, chars);
    }
    return opened ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativePlay(JNIEnv*, jobject) {
    trackforge::Engine::Instance().Play();
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativePause(JNIEnv*, jobject) {
    trackforge::Engine::Instance().Pause();
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeSeek(JNIEnv*, jobject, jlong positionMs) {
    trackforge::Engine::Instance().Seek(static_cast<int64_t>(positionMs));
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeRelease(JNIEnv*, jobject) {
    trackforge::Engine::Instance().Release();
}

JNIEXPORT jstring JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeGetPreparedUri(JNIEnv* env, jobject) {
    return env->NewStringUTF(trackforge::Engine::Instance().PreparedUri().c_str());
}

JNIEXPORT jlong JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeGetPositionMs(JNIEnv*, jobject) {
    return static_cast<jlong>(trackforge::Engine::Instance().PositionMs());
}

JNIEXPORT jlong JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeGetDurationMs(JNIEnv*, jobject) {
    return static_cast<jlong>(trackforge::Engine::Instance().DurationMs());
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeIsPlaying(JNIEnv*, jobject) {
    return trackforge::Engine::Instance().IsPlaying() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeIsEnded(JNIEnv*, jobject) {
    return trackforge::Engine::Instance().Ended() ? JNI_TRUE : JNI_FALSE;
}

/** Host/instrumentation null test: unity DSP is bit-exact for float buffers. */
JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeDspUnityIsBitExact(
    JNIEnv* env, jobject /* this */, jfloatArray input) {
    const jsize n = env->GetArrayLength(input);
    if (n <= 0) return JNI_TRUE;
    jfloat* in = env->GetFloatArrayElements(input, nullptr);
    std::vector<float> out(static_cast<size_t>(n));
    // Force a true unity chain, then both free functions must be bit-exact.
    trackforge::DspParams unity{};
    unity.limiterOn = false;
    unity.ditherOn = false;
    unity.eqEnabled = false;
    unity.trimDb = 0.f;
    unity.rgGainDb = 0.f;
    unity.rgPreampDb = 0.f;
    unity.masterVolume = 1.f;
    trackforge::DspBus testBus;
    testBus.Configure(unity);
    testBus.SourceFramesFor(1);

    trackforge::DspProcessUnity(in, out.data(), static_cast<int>(n), 1);
    bool exact = true;
    for (jsize i = 0; i < n; ++i) {
        if (in[i] != out[static_cast<size_t>(i)]) {
            exact = false;
            break;
        }
    }
    if (exact) {
        testBus.Process(in, out.data(), static_cast<int>(n), 1);
        for (jsize i = 0; i < n; ++i) {
            if (in[i] != out[static_cast<size_t>(i)]) {
                exact = false;
                break;
            }
        }
    }
    env->ReleaseFloatArrayElements(input, in, JNI_ABORT);
    return exact ? JNI_TRUE : JNI_FALSE;
}

/**
 * Apply a full DSP parameter snapshot.
 * [eqBandsPacked] layout per band (6 floats): type, freqHz, gainDb, q, enabled(0/1), pad
 */
JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeConfigureDsp(
    JNIEnv* env,
    jobject /* this */,
    jfloat trimDb,
    jfloat rgGainDb,
    jfloat rgPeak,
    jfloat rgPreampDb,
    jboolean clipProtection,
    jboolean eqEnabled,
    jfloat eqPreampDb,
    jfloatArray eqBandsPacked,
    jint eqBandCount,
    jboolean limiterOn,
    jfloat limiterCeilingDb,
    jboolean ditherOn,
    jint outputBitDepth,
    jfloat masterVolume,
    jint sampleRate,
    jfloat balance,
    jfloat width,
    jboolean mono,
    jboolean reverbEnabled,
    jfloat reverbDecaySec,
    jfloat reverbPreDelayMs,
    jfloat reverbDamping,
    jfloat reverbDiffusion,
    jfloat reverbWet,
    jfloat reverbDry,
    jfloat reverbWetLowCutHz,
    jfloat reverbSize,
    jfloat reverbDampingHz,
    jfloat tempoRatio,
    jfloat pitchSemitones,
    jfloat pitchCents,
    jboolean formantPreserve,
    jint eqSwapGen) {
    trackforge::DspParams p{};
    p.eqSwapGen = static_cast<uint32_t>(eqSwapGen);  // R12-15 structural swap counter
    p.trimDb = trimDb;
    p.rgGainDb = rgGainDb;
    p.rgPeak = rgPeak;
    p.rgPreampDb = rgPreampDb;
    p.clipProtection = clipProtection == JNI_TRUE;
    p.eqEnabled = eqEnabled == JNI_TRUE;
    p.eqPreampDb = eqPreampDb;
    p.limiterOn = limiterOn == JNI_TRUE;
    p.limiterCeilingDb = limiterCeilingDb;
    p.ditherOn = ditherOn == JNI_TRUE;
    p.outputBitDepth = outputBitDepth;
    p.masterVolume = masterVolume;
    p.sampleRate = sampleRate > 0 ? sampleRate : 48000;
    p.balance = balance;
    p.width = width;
    p.mono = mono == JNI_TRUE;
    p.reverb.enabled = reverbEnabled == JNI_TRUE;
    p.reverb.decaySec = reverbDecaySec;
    p.reverb.preDelayMs = reverbPreDelayMs;
    p.reverb.damping = reverbDamping;
    p.reverb.diffusion = reverbDiffusion;
    p.reverb.wet = reverbWet;
    p.reverb.dry = reverbDry;
    p.reverb.wetLowCutHz = reverbWetLowCutHz;
    p.reverb.size = reverbSize > 0.f ? reverbSize : 1.f;
    p.reverb.dampingHz = reverbDampingHz;  // ≤0: migrate the legacy 0–1 damping (R12-07)
    p.stretch.tempoRatio = tempoRatio > 0.f ? tempoRatio : 1.f;
    p.stretch.pitchSemitones = pitchSemitones;
    p.stretch.pitchCents = pitchCents;
    p.stretch.formantPreserve = formantPreserve == JNI_TRUE;

    int n = eqBandCount;
    if (n < 0) n = 0;
    if (n > trackforge::DspParams::kMaxEqBands) n = trackforge::DspParams::kMaxEqBands;
    p.eqBandCount = n;

    if (eqBandsPacked != nullptr && n > 0) {
        const jsize len = env->GetArrayLength(eqBandsPacked);
        jfloat* raw = env->GetFloatArrayElements(eqBandsPacked, nullptr);
        const int stride = 6;
        for (int i = 0; i < n; ++i) {
            const int base = i * stride;
            if (base + 4 >= len) break;
            auto& b = p.eqBands[i];
            const int type = static_cast<int>(raw[base + 0]);
            b.type = static_cast<trackforge::EqBandType>(type);
            b.freqHz = raw[base + 1];
            b.gainDb = raw[base + 2];
            b.q = raw[base + 3];
            b.enabled = raw[base + 4] >= 0.5f;
        }
        env->ReleaseFloatArrayElements(eqBandsPacked, raw, JNI_ABORT);
    }

    trackforge::DspConfigure(p);
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeDspIsUnity(JNIEnv*, jobject) {
    return trackforge::DspIsUnity() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativePrepareNextFd(
    JNIEnv* env, jobject /* this */, jint fd, jstring uri, jlong durationMs, jlong startPositionMs) {
    const char* chars = uri != nullptr ? env->GetStringUTFChars(uri, nullptr) : nullptr;
    const bool opened = trackforge::Engine::Instance().PrepareNextFd(
        static_cast<int>(fd),
        chars,
        static_cast<int64_t>(durationMs),
        static_cast<int64_t>(startPositionMs));
    if (chars != nullptr) {
        env->ReleaseStringUTFChars(uri, chars);
    }
    return opened ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeBeginTransition(
    JNIEnv*, jobject, jlong crossfadeMs) {
    trackforge::Engine::Instance().BeginTransition(static_cast<int64_t>(crossfadeMs));
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativePromoteNextNow(JNIEnv*, jobject) {
    return trackforge::Engine::Instance().PromoteNextNow() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeCancelNext(JNIEnv*, jobject) {
    trackforge::Engine::Instance().CancelNext();
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeHasNextPrepared(JNIEnv*, jobject) {
    return trackforge::Engine::Instance().HasNextPrepared() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeGetNextUri(JNIEnv* env, jobject) {
    return env->NewStringUTF(trackforge::Engine::Instance().NextUri().c_str());
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeTransitionComplete(JNIEnv*, jobject) {
    return trackforge::Engine::Instance().TransitionComplete() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeClearTransitionComplete(JNIEnv*, jobject) {
    trackforge::Engine::Instance().ClearTransitionComplete();
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeRebuildStream(
    JNIEnv*, jobject, jint sampleRateOverrideHz, jboolean resumePlaying, jlong resumePositionMs) {
    trackforge::Engine::Instance().RebuildStream(
        static_cast<int>(sampleRateOverrideHz),
        resumePlaying == JNI_TRUE,
        static_cast<int64_t>(resumePositionMs));
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativePrepareStems(
    JNIEnv* env,
    jobject /* this */,
    jintArray fds,
    jobjectArray uris,
    jlongArray durationsMs,
    jlong startPositionMs,
    jstring logicalUri) {
    if (fds == nullptr) return JNI_FALSE;
    const jsize n = env->GetArrayLength(fds);
    if (n <= 0) return JNI_FALSE;

    jint* fd_elems = env->GetIntArrayElements(fds, nullptr);
    jlong* dur_elems = durationsMs != nullptr ? env->GetLongArrayElements(durationsMs, nullptr) : nullptr;
    const jsize dur_n = durationsMs != nullptr ? env->GetArrayLength(durationsMs) : 0;
    const jsize uri_n = uris != nullptr ? env->GetArrayLength(uris) : 0;

    std::vector<int> fd_vec(static_cast<size_t>(n));
    std::vector<int64_t> dur_vec(static_cast<size_t>(n), 0);
    std::vector<std::string> uri_store(static_cast<size_t>(n));
    std::vector<const char*> uri_ptrs(static_cast<size_t>(n), "");

    for (jsize i = 0; i < n; ++i) {
        fd_vec[static_cast<size_t>(i)] = fd_elems != nullptr ? static_cast<int>(fd_elems[i]) : -1;
        if (dur_elems != nullptr && i < dur_n) {
            dur_vec[static_cast<size_t>(i)] = static_cast<int64_t>(dur_elems[i]);
        }
        if (uris != nullptr && i < uri_n) {
            auto jstr = static_cast<jstring>(env->GetObjectArrayElement(uris, i));
            if (jstr != nullptr) {
                const char* chars = env->GetStringUTFChars(jstr, nullptr);
                uri_store[static_cast<size_t>(i)] = chars ? chars : "";
                env->ReleaseStringUTFChars(jstr, chars);
                env->DeleteLocalRef(jstr);
            }
        }
        uri_ptrs[static_cast<size_t>(i)] = uri_store[static_cast<size_t>(i)].c_str();
    }

    const char* logical = nullptr;
    if (logicalUri != nullptr) {
        logical = env->GetStringUTFChars(logicalUri, nullptr);
    }

    const bool opened = trackforge::Engine::Instance().PrepareStems(
        fd_vec.data(),
        uri_ptrs.data(),
        dur_vec.data(),
        static_cast<int>(n),
        static_cast<int64_t>(startPositionMs),
        logical);

    if (logical != nullptr) {
        env->ReleaseStringUTFChars(logicalUri, logical);
    }
    if (fd_elems != nullptr) {
        env->ReleaseIntArrayElements(fds, fd_elems, JNI_ABORT);
    }
    if (dur_elems != nullptr) {
        env->ReleaseLongArrayElements(durationsMs, dur_elems, JNI_ABORT);
    }
    return opened ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeSetStemGains(
    JNIEnv* env, jobject /* this */, jfloatArray gains) {
    if (gains == nullptr) {
        trackforge::Engine::Instance().SetStemGains(nullptr, 0);
        return;
    }
    const jsize n = env->GetArrayLength(gains);
    jfloat* raw = env->GetFloatArrayElements(gains, nullptr);
    trackforge::Engine::Instance().SetStemGains(raw, static_cast<int>(n));
    if (raw != nullptr) {
        env->ReleaseFloatArrayElements(gains, raw, JNI_ABORT);
    }
}

JNIEXPORT jint JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeStemCount(JNIEnv*, jobject) {
    return static_cast<jint>(trackforge::Engine::Instance().StemCount());
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativePrepareIncomingStems(
    JNIEnv* env,
    jobject /* this */,
    jintArray fds,
    jobjectArray uris,
    jlongArray durationsMs,
    jlong startPositionMs,
    jstring logicalUri) {
    if (fds == nullptr) return JNI_FALSE;
    const jsize n = env->GetArrayLength(fds);
    if (n <= 0) return JNI_FALSE;

    jint* fd_elems = env->GetIntArrayElements(fds, nullptr);
    jlong* dur_elems = durationsMs != nullptr ? env->GetLongArrayElements(durationsMs, nullptr) : nullptr;
    const jsize dur_n = durationsMs != nullptr ? env->GetArrayLength(durationsMs) : 0;
    const jsize uri_n = uris != nullptr ? env->GetArrayLength(uris) : 0;

    std::vector<int> fd_vec(static_cast<size_t>(n));
    std::vector<int64_t> dur_vec(static_cast<size_t>(n), 0);
    std::vector<std::string> uri_store(static_cast<size_t>(n));
    std::vector<const char*> uri_ptrs(static_cast<size_t>(n), "");

    for (jsize i = 0; i < n; ++i) {
        fd_vec[static_cast<size_t>(i)] = fd_elems != nullptr ? static_cast<int>(fd_elems[i]) : -1;
        if (dur_elems != nullptr && i < dur_n) {
            dur_vec[static_cast<size_t>(i)] = static_cast<int64_t>(dur_elems[i]);
        }
        if (uris != nullptr && i < uri_n) {
            auto jstr = static_cast<jstring>(env->GetObjectArrayElement(uris, i));
            if (jstr != nullptr) {
                const char* chars = env->GetStringUTFChars(jstr, nullptr);
                uri_store[static_cast<size_t>(i)] = chars ? chars : "";
                env->ReleaseStringUTFChars(jstr, chars);
                env->DeleteLocalRef(jstr);
            }
        }
        uri_ptrs[static_cast<size_t>(i)] = uri_store[static_cast<size_t>(i)].c_str();
    }

    const char* logical = nullptr;
    if (logicalUri != nullptr) {
        logical = env->GetStringUTFChars(logicalUri, nullptr);
    }

    const bool opened = trackforge::Engine::Instance().PrepareIncomingStems(
        fd_vec.data(),
        uri_ptrs.data(),
        dur_vec.data(),
        static_cast<int>(n),
        static_cast<int64_t>(startPositionMs),
        logical);

    if (logical != nullptr) {
        env->ReleaseStringUTFChars(logicalUri, logical);
    }
    if (fd_elems != nullptr) {
        env->ReleaseIntArrayElements(fds, fd_elems, JNI_ABORT);
    }
    if (dur_elems != nullptr) {
        env->ReleaseLongArrayElements(durationsMs, dur_elems, JNI_ABORT);
    }
    return opened ? JNI_TRUE : JNI_FALSE;
}

/**
 * §8.1 dual front end: per-track parameters of the prepared next song (trim,
 * ReplayGain + preamp, clip protection, tempo/pitch). The limiter flag only
 * selects the clip-protection rule (R8.8-03); the shared chain is untouched.
 */
JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeConfigureNextDsp(
    JNIEnv*,
    jobject,
    jfloat trimDb,
    jfloat rgGainDb,
    jfloat rgPeak,
    jfloat rgPreampDb,
    jboolean clipProtection,
    jboolean limiterOn,
    jfloat tempoRatio,
    jfloat pitchSemitones,
    jfloat pitchCents,
    jboolean formantPreserve) {
    trackforge::DspParams p{};
    p.trimDb = trimDb;
    p.rgGainDb = rgGainDb;
    p.rgPeak = rgPeak;
    p.rgPreampDb = rgPreampDb;
    p.clipProtection = clipProtection == JNI_TRUE;
    p.limiterOn = limiterOn == JNI_TRUE;
    p.stretch.tempoRatio = tempoRatio > 0.f ? tempoRatio : 1.f;
    p.stretch.pitchSemitones = pitchSemitones;
    p.stretch.pitchCents = pitchCents;
    p.stretch.formantPreserve = formantPreserve == JNI_TRUE;
    trackforge::DspConfigureNext(p);
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeBeginStemTransition(
    JNIEnv*, jobject, jlong crossfadeMs) {
    trackforge::Engine::Instance().BeginStemTransition(static_cast<int64_t>(crossfadeMs));
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeBeginVariantSwap(
    JNIEnv*, jobject, jlong crossfadeMs) {
    trackforge::Engine::Instance().BeginVariantSwap(static_cast<int64_t>(crossfadeMs));
}

JNIEXPORT jint JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeIncomingStemCount(JNIEnv*, jobject) {
    return static_cast<jint>(trackforge::Engine::Instance().IncomingStemCount());
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeSetPracticeOverlay(
    JNIEnv*,
    jobject,
    jint channelIso,
    jboolean metroOn,
    jfloat bpm,
    jint num,
    jint den,
    jlong offsetMs,
    jfloat gain,
    jint countInBeats) {
    trackforge::DspSetPracticeOverlay(
        static_cast<int>(channelIso),
        metroOn == JNI_TRUE,
        bpm,
        static_cast<int>(num),
        static_cast<int>(den),
        static_cast<int64_t>(offsetMs),
        gain,
        static_cast<int>(countInBeats));
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeCountInActive(JNIEnv*, jobject) {
    return trackforge::DspCountInActive() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeSetLoop(
    JNIEnv*, jobject, jlong startMs, jlong endMs) {
    trackforge::Engine::Instance().SetLoop(static_cast<int64_t>(startMs), static_cast<int64_t>(endMs));
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeClearLoop(JNIEnv*, jobject) {
    trackforge::Engine::Instance().ClearLoop();
}

JNIEXPORT jlong JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeLoopWrapCount(JNIEnv*, jobject) {
    return static_cast<jlong>(trackforge::Engine::Instance().LoopWrapCount());
}

// --- §8.3b transport events (BN-232) -------------------------------------------

/** Drains up to out.size / 8 events, 8 longs each: seq, type, frame, presentationNs, token, arg0..arg2. */
JNIEXPORT jint JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeDrainEvents(JNIEnv* env, jobject, jlongArray out) {
    constexpr int kFields = 8;
    constexpr int kBatch = 64;
    if (out == nullptr) return 0;
    int max = static_cast<int>(env->GetArrayLength(out)) / kFields;
    if (max <= 0) return 0;
    if (max > kBatch) max = kBatch;
    trackforge::TransportEvent events[kBatch];
    const int n = trackforge::Engine::Instance().DrainTransportEvents(events, max);
    jlong flat[kBatch * kFields];
    for (int i = 0; i < n; ++i) {
        jlong* f = flat + i * kFields;
        f[0] = static_cast<jlong>(events[i].seq);
        f[1] = static_cast<jlong>(events[i].type);
        f[2] = static_cast<jlong>(events[i].frame);
        f[3] = static_cast<jlong>(events[i].presentationNs);
        f[4] = static_cast<jlong>(events[i].token);
        f[5] = static_cast<jlong>(events[i].arg0);
        f[6] = static_cast<jlong>(events[i].arg1);
        f[7] = static_cast<jlong>(events[i].arg2);
    }
    if (n > 0) env->SetLongArrayRegion(out, 0, n * kFields, flat);
    return static_cast<jint>(n);
}

JNIEXPORT jlong JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeCurrentItemToken(JNIEnv*, jobject) {
    return static_cast<jlong>(trackforge::Engine::Instance().CurrentItemToken());
}

JNIEXPORT jlong JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeNextItemToken(JNIEnv*, jobject) {
    return static_cast<jlong>(trackforge::Engine::Instance().NextItemToken());
}

// --- §8.6 output configuration / stream info -----------------------------------

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeConfigureOutput(
    JNIEnv* env, jobject, jint perfMode, jint bitDepth, jint bufferFrames, jint resamplerQuality,
    jint forcedRateHz, jintArray supportedRates) {
    trackforge::OutputConfig cfg;
    cfg.perfMode = static_cast<int>(perfMode);
    cfg.bitDepth = static_cast<int>(bitDepth);
    cfg.bufferFrames = static_cast<int>(bufferFrames);
    cfg.resamplerQuality = static_cast<int>(resamplerQuality);
    cfg.forcedRateHz = static_cast<int>(forcedRateHz);
    if (supportedRates != nullptr) {
        const jsize n = env->GetArrayLength(supportedRates);
        const jsize take = n < trackforge::OutputConfig::kMaxRates ? n : trackforge::OutputConfig::kMaxRates;
        if (take > 0) {
            jint values[trackforge::OutputConfig::kMaxRates];
            env->GetIntArrayRegion(supportedRates, 0, take, values);
            for (jsize i = 0; i < take; ++i) cfg.supportedRates[i] = static_cast<int>(values[i]);
            cfg.supportedRateCount = static_cast<int>(take);
        }
    }
    trackforge::Engine::Instance().ConfigureOutput(cfg);
}

JNIEXPORT jintArray JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeOutputInfo(JNIEnv* env, jobject) {
    int32_t info[6] = {0, 0, 0, 0, 0, 0};
    trackforge::Engine::Instance().GetOutputInfo(info);
    jintArray result = env->NewIntArray(6);
    if (result) {
        const jint values[6] = {info[0], info[1], info[2], info[3], info[4], info[5]};
        env->SetIntArrayRegion(result, 0, 6, values);
    }
    return result;
}

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeSetWindowEnd(JNIEnv*, jobject, jlong endMs, jboolean nextLane) {
    if (nextLane == JNI_TRUE) {
        trackforge::Engine::Instance().SetNextWindowEndMs(static_cast<int64_t>(endMs));
    } else {
        trackforge::Engine::Instance().SetWindowEndMs(static_cast<int64_t>(endMs));
    }
}

JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeTakeRouteLost(JNIEnv*, jobject) {
    return trackforge::Engine::Instance().TakeRouteLost() ? JNI_TRUE : JNI_FALSE;
}

}  // extern "C"

extern "C" JNIEXPORT jint JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeFailureCode(JNIEnv*, jobject) { return trackforge::Engine::Instance().FailureCode(); }
extern "C" JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeIsBuffering(JNIEnv*, jobject) { return trackforge::Engine::Instance().IsBuffering() ? JNI_TRUE : JNI_FALSE; }

extern "C" JNIEXPORT jlongArray JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeCallbackDiagnostics(JNIEnv* env, jobject) {
    const jlong values[] = {trackforge::callbackCount.load(), trackforge::callbackMaxNs.load(), trackforge::callbackUnderruns.load(), trackforge::callbackBlockingWork.load(), trackforge::callbackJoinUnderruns.load()};
    jlongArray result = env->NewLongArray(5);
    if (result) env->SetLongArrayRegion(result, 0, 5, values);
    return result;
}

// §8.1 [R8.1-07] / §12 [R12-04] EQ spectrum overlay (BN-213). The callback only writes the tap;
// the window copy, FFT and band reduction run here on the calling (non-realtime) thread.
namespace {
std::mutex gSpectrumMutex;
trackforge::SpectrumAnalyzer* gSpectrumAnalyzer = nullptr;
std::vector<float> gSpectrumBands;
}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeSetSpectrumEnabled(JNIEnv*, jobject, jboolean on) {
    trackforge::DspBus::Instance().Spectrum().SetEnabled(on == JNI_TRUE);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeReadSpectrum(
    JNIEnv* env, jobject, jfloatArray out, jfloat minHz, jfloat maxHz) {
    if (out == nullptr) return JNI_FALSE;
    const jsize bands = env->GetArrayLength(out);
    if (bands <= 0) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(gSpectrumMutex);
    if (gSpectrumAnalyzer == nullptr) gSpectrumAnalyzer = new trackforge::SpectrumAnalyzer();
    if (gSpectrumBands.size() != static_cast<size_t>(bands)) gSpectrumBands.assign(static_cast<size_t>(bands), 0.f);
    if (!gSpectrumAnalyzer->Analyze(trackforge::DspBus::Instance().Spectrum(), gSpectrumBands.data(),
                                    static_cast<int>(bands), minHz, maxHz)) {
        return JNI_FALSE;
    }
    env->SetFloatArrayRegion(out, 0, bands, gSpectrumBands.data());
    return JNI_TRUE;
}
