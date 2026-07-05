#include <jni.h>

#include "trackforge_engine.h"

extern "C" JNIEXPORT jstring JNICALL
Java_dev_trackforge_player_engine_audio_NativeEngine_nativeGetVersion(
    JNIEnv* env, jobject /* this */) {
    return env->NewStringUTF(trackforge::EngineVersion());
}
