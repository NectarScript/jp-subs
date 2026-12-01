// JNI bridge between the Kotlin app and whisper.cpp.
// Turns a chunk of 16 kHz mono audio into English text (Whisper's "translate" task).

#include <jni.h>
#include <string>
#include <android/log.h>
#include "whisper.h"

#define TAG "JpSubsNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_jpsubs_app_Whisper_nativeInit(JNIEnv *env, jclass, jstring modelPath) {
    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(path, cparams);
    env->ReleaseStringUTFChars(modelPath, path);
    LOGI("model loaded: %p", ctx);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL
Java_com_jpsubs_app_Whisper_nativeFree(JNIEnv *, jclass, jlong ctxPtr) {
    auto *ctx = reinterpret_cast<whisper_context *>(ctxPtr);
    if (ctx) whisper_free(ctx);
}

// mode: 0 = translate Japanese -> English, 1 = Japanese transcript (no translation)
JNIEXPORT jstring JNICALL
Java_com_jpsubs_app_Whisper_nativeTranscribe(JNIEnv *env, jclass, jlong ctxPtr,
                                             jfloatArray samples, jint threads,
                                             jint beamSize, jint mode, jint audioCtx,
                                             jstring prompt) {
    auto *ctx = reinterpret_cast<whisper_context *>(ctxPtr);
    if (!ctx) return env->NewStringUTF("");

    whisper_full_params p = whisper_full_default_params(
            beamSize > 1 ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads;
    p.language = "ja";
    p.translate = (mode == 0);
    p.no_context = true;
    p.no_timestamps = true;
    p.single_segment = false;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_special = false;
    p.print_timestamps = false;
    p.suppress_blank = true;
    p.suppress_nst = true;       // skip "(music)", "[applause]" style tokens
    p.no_speech_thold = 0.6f;
    p.audio_ctx = audioCtx;      // 0 = full 30 s window; smaller = faster, slightly less accurate
    if (beamSize > 1) p.beam_search.beam_size = beamSize;
    else p.greedy.best_of = 2;

    const char *promptChars = nullptr;
    if (prompt != nullptr) {
        promptChars = env->GetStringUTFChars(prompt, nullptr);
        if (promptChars[0] != '\0') p.initial_prompt = promptChars;
    }

    jsize n = env->GetArrayLength(samples);
    jfloat *data = env->GetFloatArrayElements(samples, nullptr);
    int rc = whisper_full(ctx, p, data, n);
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);
    if (promptChars) env->ReleaseStringUTFChars(prompt, promptChars);
    if (rc != 0) return env->NewStringUTF("");

    std::string out;
    const int segs = whisper_full_n_segments(ctx);
    for (int i = 0; i < segs; i++) {
        // Drop segments Whisper itself thinks are not speech (music, noise).
        if (whisper_full_get_segment_no_speech_prob(ctx, i) > 0.6f) continue;
        const char *t = whisper_full_get_segment_text(ctx, i);
        if (t) out += t;
    }
    return env->NewStringUTF(out.c_str());
}

} // extern "C"
