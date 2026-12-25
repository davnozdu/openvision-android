/* JNI for the xreal-tts engine: Silero v5.6 RU + neural accentor, C99/NEON (see xrealtts/). */
#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "xrealtts/silero.h"
#include "xrealtts/stress.h"

typedef struct {
    silero_t silero;
    stress_dict_t dict;
} tts_t;

/* The accentor lives in the voice model file as "acc.*" tensors. */
static void attach_accentor(tts_t *t) {
    for (uint32_t i = 0; i < t->silero.num_tensors; i++) {
        if (strcmp(t->silero.entries[i].name, "acc.meta") != 0) continue;
        const float *meta = (const float *)silero_get(&t->silero, "acc.meta").data;
        t->dict.ng_count = (uint32_t)meta[0];
        t->dict.unk_id = (uint32_t)meta[1];
        t->dict.emb_scale = meta[2];
        t->dict.ng_offs = (const uint32_t *)silero_get(&t->silero, "acc.ng_offs").data;
        t->dict.ng_data = (const uint8_t *)silero_get(&t->silero, "acc.ng_data").data;
        t->dict.emb_q8 = (const int8_t *)silero_get(&t->silero, "acc.emb_q8").data;
        for (int l = 0; l < 4; l++) {
            char wn[16], bn[16];
            snprintf(wn, sizeof wn, "acc.w%d", l);
            snprintf(bn, sizeof bn, "acc.b%d", l);
            t->dict.w[l] = (const float *)silero_get(&t->silero, wn).data;
            t->dict.b[l] = (const float *)silero_get(&t->silero, bn).data;
        }
        return;
    }
}

JNIEXPORT jlong JNICALL
Java_com_davnozdu_openvision_speech_NativeTts_nativeOpen(JNIEnv *env, jclass c, jstring path, jint threads) {
    (void)c;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) return 0;
    tts_t *t = calloc(1, sizeof *t);
    int ok = t && silero_open(&t->silero, p, threads) == 0;
    (*env)->ReleaseStringUTFChars(env, path, p);
    if (!ok) { free(t); return 0; }
    attach_accentor(t);
    return (jlong)(intptr_t)t;
}

/* text: UTF-8 bytes of one phrase. Returns 48 kHz mono PCM16, or null when there is nothing to say. */
JNIEXPORT jshortArray JNICALL
Java_com_davnozdu_openvision_speech_NativeTts_nativeSynthesize(JNIEnv *env, jclass c, jlong h, jbyteArray text,
                                                              jint voice, jfloat speed) {
    (void)c;
    tts_t *t = (tts_t *)(intptr_t)h;
    if (!t || !text) return NULL;
    jsize n = (*env)->GetArrayLength(env, text);
    if (n <= 0 || n > 4000) return NULL;
    size_t cap = (size_t)n * 12 + 256; /* digits grow into words */
    char *in = malloc((size_t)n + 1), *norm = malloc(cap);
    int32_t *ids = malloc(2048 * sizeof *ids);
    float *pcm = NULL;
    int ns = 0;
    if (in && norm && ids) {
        (*env)->GetByteArrayRegion(env, text, 0, n, (jbyte *)in);
        in[n] = 0;
        normalize_and_stress(&t->dict, in, norm, cap);
        int k = silero_tokenize(norm, ids, 2048);
        if (k > 3) ns = silero_synthesize(&t->silero, ids, k, voice, speed, &pcm);
    }
    free(in); free(norm); free(ids);
    if (ns <= 0 || !pcm) { free(pcm); return NULL; }
    int16_t *s = malloc((size_t)ns * sizeof *s);
    if (!s) { free(pcm); return NULL; }
    for (int i = 0; i < ns; i++) {
        float v = pcm[i] * 32767.0f;
        s[i] = (int16_t)(v > 32767.0f ? 32767.0f : v < -32768.0f ? -32768.0f : v);
    }
    free(pcm);
    jshortArray out = (*env)->NewShortArray(env, ns);
    if (out) (*env)->SetShortArrayRegion(env, out, 0, ns, s);
    free(s);
    return out;
}

JNIEXPORT void JNICALL
Java_com_davnozdu_openvision_speech_NativeTts_nativeClose(JNIEnv *env, jclass c, jlong h) {
    (void)env; (void)c;
    tts_t *t = (tts_t *)(intptr_t)h;
    if (!t) return;
    stress_close(&t->dict);
    silero_close(&t->silero);
    free(t);
}
