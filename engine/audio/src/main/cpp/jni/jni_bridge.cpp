#include <jni.h>

#include <vector>

#include "trackforge_engine.h"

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

JNIEXPORT void JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativePrepareFd(
    JNIEnv* env, jobject /* this */, jint fd, jstring uri, jlong durationMs, jlong startPositionMs) {
    const char* chars = uri != nullptr ? env->GetStringUTFChars(uri, nullptr) : nullptr;
    // Ownership of fd transfers to the engine (closed on Release).
    trackforge::Engine::Instance().PrepareFd(
        static_cast<int>(fd),
        chars,
        static_cast<int64_t>(durationMs),
        static_cast<int64_t>(startPositionMs));
    if (chars != nullptr) {
        env->ReleaseStringUTFChars(uri, chars);
    }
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
    // Treat as mono frames for the test path.
    trackforge::DspProcessUnity(in, out.data(), static_cast<int>(n), 1);
    bool exact = true;
    for (jsize i = 0; i < n; ++i) {
        if (in[i] != out[static_cast<size_t>(i)]) {
            exact = false;
            break;
        }
    }
    env->ReleaseFloatArrayElements(input, in, JNI_ABORT);
    return exact ? JNI_TRUE : JNI_FALSE;
}

}  // extern "C"
