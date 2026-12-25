/* JNI for llama.cpp: a small model that turns a phrase into a command. Used from one thread. */
#include <jni.h>
#include <android/log.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "llama.h"
#include "ggml-cpu.h"

#pragma clang diagnostic ignored "-Wdeprecated-declarations"

enum { CONTEXT = 1024, ROOM = 1024 };

typedef struct {
    struct llama_model *model;
    struct llama_context *ctx;
    struct ggml_threadpool *pool;
    /* The last prompt: its beginning, the same every time, is not read again. */
    llama_token held[CONTEXT];
    int count;
    long end; /* of the time allowed for the answer */
} brain_t;

static void quiet(enum ggml_log_level level, const char *text, void *data) {
    (void)data;
    if (level == GGML_LOG_LEVEL_ERROR) __android_log_write(ANDROID_LOG_WARN, "Commands", text);
}

static long now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (long)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

/* Asked by the engine all through its work, so that even a step that has begun ends in time. */
static bool late(void *data) { return now() >= ((const brain_t *)data)->end; }

static void release(brain_t *b) {
    if (!b) return;
    if (b->ctx) llama_free(b->ctx);
    if (b->pool) ggml_threadpool_free(b->pool);
    if (b->model) llama_model_free(b->model);
    free(b);
}

JNIEXPORT jlong JNICALL
Java_com_davnozdu_openvision_llm_NativeCommands_nativeOpen(JNIEnv *env, jclass c, jstring path, jint threads) {
    (void)c;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) return 0;
    llama_log_set(quiet, NULL);
    llama_backend_init();
    brain_t *b = calloc(1, sizeof *b);
    if (b) {
        struct llama_model_params mp = llama_model_default_params();
        mp.n_gpu_layers = 0;
        b->model = llama_model_load_from_file(p, mp);
        if (b->model) {
            struct llama_context_params cp = llama_context_default_params();
            cp.n_ctx = CONTEXT;
            cp.n_batch = CONTEXT;
            cp.swa_full = true; /* or the beginning could not be kept */
            cp.n_threads = threads;
            cp.n_threads_batch = threads;
            b->ctx = llama_init_from_model(b->model, cp);
            /* Lasting threads, or new ones would be started for every token; between the phrases they sleep. */
            struct ggml_threadpool_params tp = ggml_threadpool_params_default(threads);
            tp.poll = 0;
            if (b->ctx) llama_set_abort_callback(b->ctx, late, b);
            if (b->ctx && (b->pool = ggml_threadpool_new(&tp))) llama_attach_threadpool(b->ctx, b->pool, b->pool);
        }
    }
    (*env)->ReleaseStringUTFChars(env, path, p);
    if (b && b->ctx) return (jlong)(intptr_t)b;
    release(b);
    return 0;
}

/* What these are called with is taken from the phrase itself, see Slots: their names are the whole answer. */
static const char *const enough[] = {"call:call_contact{", "call:set_alarm{", "call:set_timer{", "call:set_reminder{", "call:add_note{", "call:add_calendar_event{", "call:open_app{",
                                     "call:cancel_timer{", "call:cancel_reminder{", "call:cancel_alarm{", "call:list_reminders{", "call:find_notes{"};

static bool told(const char *out, int len) {
    for (size_t i = 0; i < sizeof enough / sizeof *enough; i++) {
        int n = (int)strlen(enough[i]);
        if (len >= n && memcmp(out + len - n, enough[i], (size_t)n) == 0) return true;
    }
    return false;
}

/* The likeliest answer as UTF-8 bytes, only as much of it as is needed; null when the model failed or did not finish in time.
 * Empty: not a command, which its first token tells. */
JNIEXPORT jbyteArray JNICALL
Java_com_davnozdu_openvision_llm_NativeCommands_nativeAsk(JNIEnv *env, jclass c, jlong h, jbyteArray prompt, jint most, jint millis) {
    (void)c;
    brain_t *b = (brain_t *)(intptr_t)h;
    jsize n = (*env)->GetArrayLength(env, prompt);
    char *text = malloc((size_t)n + 1);
    if (!b || !text) { free(text); return NULL; }
    (*env)->GetByteArrayRegion(env, prompt, 0, n, (jbyte *)text);
    const struct llama_vocab *vocab = llama_model_get_vocab(b->model);
    llama_token tokens[CONTEXT];
    int count = llama_tokenize(vocab, text, n, tokens, CONTEXT, true, true);
    free(text);
    if (count <= 0 || most <= 0 || count + most > CONTEXT) return NULL;

    b->end = now() + millis;
    char out[ROOM];
    int len = 0;
    bool done = false;
    int kinds = llama_vocab_n_tokens(vocab);
    llama_token call = -1;
    if (llama_tokenize(vocab, "<start_function_call>", 21, &call, 1, false, true) != 1) return NULL;
    int same = 0;
    while (same < count - 1 && same < b->count && b->held[same] == tokens[same]) same++;
    if (!llama_memory_seq_rm(llama_get_memory(b->ctx), 0, same, -1)) {
        llama_memory_clear(llama_get_memory(b->ctx), true);
        same = 0;
    }
    /* The common beginning stays even when the rest is cut short. */
    b->count = same;
    struct llama_batch batch = llama_batch_get_one(tokens + same, count - same);
    llama_token next;
    for (int i = 0; i < most && !late(b); i++) {
        if (llama_decode(b->ctx, batch) != 0) {
            if (!llama_memory_seq_rm(llama_get_memory(b->ctx), 0, same, -1)) { b->count = 0; llama_memory_clear(llama_get_memory(b->ctx), true); }
            else b->count = same;
            break;
        }
        if (i == 0) { memcpy(b->held, tokens, (size_t)count * sizeof *tokens); b->count = count; }
        const float *logits = llama_get_logits_ith(b->ctx, -1);
        if (!logits) break;
        next = 0;
        for (int t = 1; t < kinds; t++) if (logits[t] > logits[next]) next = t;
        if (llama_vocab_is_eog(vocab, next) || (i == 0 && next != call)) { done = true; break; }
        int wrote = llama_token_to_piece(vocab, next, out + len, ROOM - len, 0, true);
        if (wrote < 0) break;
        len += wrote;
        if (told(out, len)) { done = true; break; }
        batch = llama_batch_get_one(&next, 1);
    }
    if (!done) return NULL;
    jbyteArray answer = (*env)->NewByteArray(env, len);
    if (answer) (*env)->SetByteArrayRegion(env, answer, 0, len, (const jbyte *)out);
    return answer;
}

JNIEXPORT void JNICALL
Java_com_davnozdu_openvision_llm_NativeCommands_nativeClose(JNIEnv *env, jclass c, jlong h) {
    (void)env; (void)c;
    release((brain_t *)(intptr_t)h);
}
