// Build facts of the loaded third-party libraries, for the About & licenses screen and the
// runtime half of the licence/packaging gates (§19.16 [R19.16-01], §21.3 [R21.3-48],
// [R21.3-49]; BN-195, BN-196). Not on any audio path: called from a background thread.

#include <jni.h>

#if defined(TF_HAVE_FFMPEG)
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libswresample/swresample.h>
}
#endif

#if defined(TF_HAVE_SOXR)
#include <soxr.h>
#endif

#include <string>

extern "C" {

// {avutil_license(), avcodec_license(), avformat_license(), swresample_license(),
//  avutil_configuration(), av_version_info()}, or null without FFmpeg. The engine links all four
// FFmpeg libraries (one libffmpeg.so; decode_lane.cpp), so each states its own licence
// (R21.3-48 asks for avutil and avcodec at least). Keep the order in step with NativeBuildInfo.kt.
JNIEXPORT jobjectArray JNICALL
Java_dev_trackforge_player_engine_audio_NativeBuildInfo_nativeFfmpegInfo(JNIEnv* env, jobject /* this */) {
#if defined(TF_HAVE_FFMPEG)
    constexpr jsize kCount = 6;
    jclass stringClass = env->FindClass("java/lang/String");
    if (stringClass == nullptr) return nullptr;
    jobjectArray out = env->NewObjectArray(kCount, stringClass, nullptr);
    if (out == nullptr) return nullptr;
    const char* values[kCount] = {
        avutil_license(), avcodec_license(), avformat_license(), swresample_license(),
        avutil_configuration(), av_version_info(),
    };
    for (jsize i = 0; i < kCount; ++i) {
        jstring s = env->NewStringUTF(values[i] != nullptr ? values[i] : "");
        if (s == nullptr) return nullptr;
        env->SetObjectArrayElement(out, i, s);
        env->DeleteLocalRef(s);
    }
    return out;
#else
    (void)env;
    return nullptr;
#endif
}

// soxr_engine() of a 44.1 kHz -> 48 kHz stereo float resampler built with the recipe the lanes
// use for [quality] (0 Fast = LQ, 1 Balanced = HQ, 2 Audiophile = VHQ; R8.6-08, BN-267), or null
// without soxr.
JNIEXPORT jstring JNICALL
Java_dev_trackforge_player_engine_audio_NativeBuildInfo_nativeSoxrEngine(JNIEnv* env, jobject /* this */, jint quality) {
#if defined(TF_HAVE_SOXR)
    unsigned long recipe = SOXR_HQ;
    if (quality == 0) recipe = SOXR_LQ;
    if (quality == 2) recipe = SOXR_VHQ;
    const soxr_io_spec_t io = soxr_io_spec(SOXR_FLOAT32_I, SOXR_FLOAT32_I);
    const soxr_quality_spec_t q = soxr_quality_spec(recipe, 0);
    const soxr_runtime_spec_t runtime = soxr_runtime_spec(1);
    soxr_error_t err = nullptr;
    soxr_t h = soxr_create(44100.0, 48000.0, 2, &err, &io, &q, &runtime);
    if (h == nullptr || err != nullptr) {
        if (h != nullptr) soxr_delete(h);
        return nullptr;
    }
    const char* name = soxr_engine(h);
    std::string copy = name != nullptr ? name : "";
    soxr_delete(h);
    return env->NewStringUTF(copy.c_str());
#else
    (void)env;
    (void)quality;
    return nullptr;
#endif
}

}  // extern "C"
