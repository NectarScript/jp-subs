// JNI bridge between the Kotlin app and whisper.cpp.
//  - Whisper: turns a chunk of 16 kHz mono audio into English (or Japanese) text.
//  - Silero VAD: tells, every 32 ms, how likely it is that someone is speaking.

#include <jni.h>
#include <atomic>
#include <string>
#include "whisper.h"
#include "ggml-backend.h"

#ifdef __ANDROID__
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "JpSubsNative", __VA_ARGS__)
#else
#include <cstdio>
#define LOGI(...) printf(__VA_ARGS__)
#endif

static void quiet_log(enum ggml_log_level, const char *, void *) {}

// Each Whisper run gets a sequence number from Kotlin. abortRun(seq) cancels that run only,
// so a late cancel can never hit the next (final) line by mistake.
static std::atomic<int> g_run_seq{-1};
static std::atomic<int> g_abort_seq{-2};
static bool abort_cb(void *) {
    return g_abort_seq.load(std::memory_order_relaxed) == g_run_seq.load(std::memory_order_relaxed);
}

extern "C" {

// Load the fastest CPU backend this phone supports (from the app's native library folder).
JNIEXPORT void JNICALL
Java_com_jpsubs_app_Native_loadBackends(JNIEnv *env, jclass, jstring libDir) {
    static bool done = false;
    if (done) return;
    whisper_log_set(quiet_log, nullptr);
    const char *dir = env->GetStringUTFChars(libDir, nullptr);
    ggml_backend_load_all_from_path(dir);
    env->ReleaseStringUTFChars(libDir, dir);
    for (size_t i = 0; i < ggml_backend_reg_count(); i++)
        LOGI("backend: %s\n", ggml_backend_reg_name(ggml_backend_reg_get(i)));
    done = true;
}

JNIEXPORT void JNICALL
Java_com_jpsubs_app_Native_abortRun(JNIEnv *, jclass, jint seq) { g_abort_seq.store(seq); }

// ---------------------------------------------------------------- Whisper

JNIEXPORT jlong JNICALL
Java_com_jpsubs_app_Native_whisperInit(JNIEnv *env, jclass, jstring modelPath) {
    whisper_log_set(quiet_log, nullptr);   // per-call logging costs time on a phone
    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    cp.flash_attn = true;                  // faster attention on ARM CPUs
    whisper_context *ctx = whisper_init_from_file_with_params(path, cp);
    env->ReleaseStringUTFChars(modelPath, path);
    LOGI("whisper loaded: %p\n", (void *) ctx);
    return reinterpret_cast<jlong>(ctx);
}

#ifdef __ANDROID__
// Read the model straight out of the APK (stored uncompressed) – no copy on disk needed.
static size_t asset_read(void *ctx, void *out, size_t n) {
    auto *a = static_cast<AAsset *>(ctx);
    size_t done = 0;
    while (done < n) {
        int r = AAsset_read(a, static_cast<char *>(out) + done, n - done);
        if (r <= 0) break;
        done += (size_t) r;
    }
    return done;
}
static bool asset_eof(void *ctx) { return AAsset_getRemainingLength64(static_cast<AAsset *>(ctx)) <= 0; }
static void asset_close(void *ctx) { AAsset_close(static_cast<AAsset *>(ctx)); }

JNIEXPORT jlong JNICALL
Java_com_jpsubs_app_Native_whisperInitAsset(JNIEnv *env, jclass, jobject jam, jstring jname) {
    whisper_log_set(quiet_log, nullptr);
    AAssetManager *am = AAssetManager_fromJava(env, jam);
    const char *name = env->GetStringUTFChars(jname, nullptr);
    AAsset *a = AAssetManager_open(am, name, AASSET_MODE_STREAMING);
    env->ReleaseStringUTFChars(jname, name);
    if (!a) return 0;
    whisper_model_loader l{};
    l.context = a; l.read = asset_read; l.eof = asset_eof; l.close = asset_close;
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    cp.flash_attn = true;
    whisper_context *ctx = whisper_init_with_params(&l, cp);   // closes the asset itself
    LOGI("whisper loaded from asset: %p\n", (void *) ctx);
    return reinterpret_cast<jlong>(ctx);
}
#endif

JNIEXPORT void JNICALL
Java_com_jpsubs_app_Native_whisperFree(JNIEnv *, jclass, jlong ctxPtr) {
    auto *ctx = reinterpret_cast<whisper_context *>(ctxPtr);
    if (ctx) whisper_free(ctx);
}

// mode: 0 = translate Japanese -> English, 1 = Japanese transcript
// audioCtx: encoder window in 20 ms frames (0 = full 30 s). Smaller = much faster.
JNIEXPORT jstring JNICALL
Java_com_jpsubs_app_Native_whisperRun(JNIEnv *env, jclass, jlong ctxPtr, jfloatArray samples,
                                     jint threads, jint beamSize, jint mode, jint audioCtx,
                                     jstring prompt, jint seq, jint maxTokens) {
    auto *ctx = reinterpret_cast<whisper_context *>(ctxPtr);
    if (!ctx) return env->NewStringUTF("");

    whisper_full_params p = whisper_full_default_params(
            beamSize > 1 ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY);
    p.n_threads        = threads;
    p.language         = "ja";
    p.translate        = (mode == 0);
    p.no_context       = true;
    p.no_timestamps    = true;
    p.single_segment   = true;     // one subtitle line per phrase, decodes faster
    p.print_progress   = false;
    p.print_realtime   = false;
    p.print_special    = false;
    p.print_timestamps = false;
    p.suppress_blank   = true;
    p.suppress_nst     = true;     // no "(music)" / "[laughs]" tokens
    p.temperature_inc  = 0.0f;     // never re-decode at higher temperature: that caused long stalls
    p.no_speech_thold  = 0.6f;
    p.audio_ctx        = audioCtx;
    p.max_tokens       = maxTokens; // scaled to the line length: stops runaway repeat loops
    g_run_seq.store(seq);
    p.abort_callback = abort_cb;
    p.abort_callback_user_data = nullptr;
    if (beamSize > 1) p.beam_search.beam_size = beamSize;
    else p.greedy.best_of = 1;

    const char *promptChars = nullptr;
    if (prompt != nullptr) {
        promptChars = env->GetStringUTFChars(prompt, nullptr);
        if (promptChars && promptChars[0] != '\0') p.initial_prompt = promptChars;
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
        if (whisper_full_get_segment_no_speech_prob(ctx, i) > 0.6f) continue;
        const char *t = whisper_full_get_segment_text(ctx, i);
        if (t) out += t;
    }
    return env->NewStringUTF(out.c_str());
}

// ---------------------------------------------------------------- Silero VAD

JNIEXPORT jlong JNICALL
Java_com_jpsubs_app_Native_vadInit(JNIEnv *env, jclass, jstring modelPath) {
    whisper_log_set(quiet_log, nullptr);
    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    whisper_vad_context_params vp = whisper_vad_default_context_params();
    vp.n_threads = 1;
    vp.use_gpu = false;
    whisper_vad_context *v = whisper_vad_init_from_file_with_params(path, vp);
    env->ReleaseStringUTFChars(modelPath, path);
    return reinterpret_cast<jlong>(v);
}

// Feed the next 512 samples (32 ms); returns speech probability 0..1. Keeps state between calls.
JNIEXPORT jfloat JNICALL
Java_com_jpsubs_app_Native_vadProb(JNIEnv *env, jclass, jlong vPtr, jfloatArray samples) {
    auto *v = reinterpret_cast<whisper_vad_context *>(vPtr);
    if (!v) return 0.0f;
    jsize n = env->GetArrayLength(samples);
    jfloat *data = env->GetFloatArrayElements(samples, nullptr);
    bool ok = whisper_vad_detect_speech_no_reset(v, data, n);
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);
    if (!ok || whisper_vad_n_probs(v) <= 0) return 0.0f;
    const float *probs = whisper_vad_probs(v);
    float mx = 0.0f;
    for (int i = 0; i < whisper_vad_n_probs(v); i++) if (probs[i] > mx) mx = probs[i];
    return mx;
}

JNIEXPORT void JNICALL
Java_com_jpsubs_app_Native_vadReset(JNIEnv *, jclass, jlong vPtr) {
    auto *v = reinterpret_cast<whisper_vad_context *>(vPtr);
    if (v) whisper_vad_reset_state(v);
}

JNIEXPORT void JNICALL
Java_com_jpsubs_app_Native_vadFree(JNIEnv *, jclass, jlong vPtr) {
    auto *v = reinterpret_cast<whisper_vad_context *>(vPtr);
    if (v) whisper_vad_free(v);
}

} // extern "C"
