/* JNI for tinyasr (Zipformer en-ru-uk int4): one live session, fed from one thread. */
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "tinyasr/tinyasr.h"

/* The calling thread, and the ones that tinyasr starts from it, stay on the fastest cores: the same words in two thirds of the time.
 * If Android does not allow it, everything goes on as it was. */
static void pin_to_fastest(void) {
    int cap[64] = {0}, n = 0, max = 0;
    for (; n < 64; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (!f) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    int big = 0;
    for (int i = 0; i < n; i++) if (max && cap[i] == max) { CPU_SET(i, &set); big++; }
    if (big >= 2) sched_setaffinity(0, sizeof set, &set);
}

typedef struct {
    tinyasr_models *models;
    tinyasr_session *session;
} asr_t;

static double mono(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (double)t.tv_sec + (double)t.tv_nsec * 1e-9;
}

JNIEXPORT jlong JNICALL
Java_com_davnozdu_openvision_speech_NativeAsr_nativeOpen(JNIEnv *env, jclass c, jstring model, jstring vad, jint threads) {
    (void)c;
    const char *mp = (*env)->GetStringUTFChars(env, model, NULL);
    const char *vp = (*env)->GetStringUTFChars(env, vad, NULL);
    char err[256] = "cannot read the model files";
    asr_t *a = calloc(1, sizeof *a);
    if (a && mp && vp) a->models = tinyasr_load_file(mp, vp, err, sizeof err);
    if (mp) (*env)->ReleaseStringUTFChars(env, model, mp);
    if (vp) (*env)->ReleaseStringUTFChars(env, vad, vp);
    if (!a || !a->models) {
        free(a);
        jclass ex = (*env)->FindClass(env, "java/lang/IllegalStateException");
        if (ex) (*env)->ThrowNew(env, ex, err);
        return 0;
    }
    pin_to_fastest();
    tinyasr_set_threads(a->models, (uint32_t)threads);
    return (jlong)(intptr_t)a;
}

/* Drops everything heard so far and starts listening anew. hints: words that are likely to be said; empty: none. */
JNIEXPORT jboolean JNICALL
Java_com_davnozdu_openvision_speech_NativeAsr_nativeReset(JNIEnv *env, jclass c, jlong h, jstring lang, jstring hints) {
    (void)c;
    asr_t *a = (asr_t *)(intptr_t)h;
    if (!a) return JNI_FALSE;
    const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
    if (!l) return JNI_FALSE;
    tinyasr_session_free(a->session);
    /* Four guesses at a time instead of one: fast speech in noise is heard better, for 4 % more time. */
    a->session = tinyasr_session_new(a->models, l, NULL, mono, 4, 1);
    (*env)->ReleaseStringUTFChars(env, lang, l);
    const char *w = a->session && hints ? (*env)->GetStringUTFChars(env, hints, NULL) : NULL;
    /* Measured on 720 spoken commands, half of them in noise: wrong words fall from 6.5 to 3.3 % at 2.5, together with nativeFinish; from 4.5 on the hints push out what was really said. */
    if (w && *w) tinyasr_session_set_context(a->session, NULL, NULL, w, 2.5f);
    if (w) (*env)->ReleaseStringUTFChars(env, hints, w);
    return a->session ? JNI_TRUE : JNI_FALSE;
}

static jbyteArray events(JNIEnv *env, const char *js) {
    if (!js) return NULL;
    jsize len = (jsize)strlen(js);
    if (len <= 2) return NULL; /* "[]" */
    jbyteArray out = (*env)->NewByteArray(env, len);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, len, (const jbyte *)js);
    return out;
}

/* Ends the phrase now: its final words. The session must be started anew after that. */
JNIEXPORT jbyteArray JNICALL
Java_com_davnozdu_openvision_speech_NativeAsr_nativeFinish(JNIEnv *env, jclass c, jlong h) {
    (void)c;
    asr_t *a = (asr_t *)(intptr_t)h;
    return a && a->session ? events(env, tinyasr_session_finish(a->session)) : NULL;
}

/* 16 kHz mono PCM16 in, JSON events (UTF-8 bytes) out. */
JNIEXPORT jbyteArray JNICALL
Java_com_davnozdu_openvision_speech_NativeAsr_nativePush(JNIEnv *env, jclass c, jlong h, jshortArray pcm, jint n) {
    (void)c;
    asr_t *a = (asr_t *)(intptr_t)h;
    if (!a || !a->session || n <= 0 || n > (*env)->GetArrayLength(env, pcm)) return NULL;
    jshort *s = malloc((size_t)n * sizeof *s);
    float *f = malloc((size_t)n * sizeof *f);
    const char *js = NULL;
    if (s && f) {
        (*env)->GetShortArrayRegion(env, pcm, 0, n, s);
        for (int i = 0; i < n; i++) f[i] = (float)s[i] / 32768.0f;
        js = tinyasr_session_push(a->session, f, (size_t)n);
    }
    free(s); free(f);
    return events(env, js);
}

JNIEXPORT void JNICALL
Java_com_davnozdu_openvision_speech_NativeAsr_nativeClose(JNIEnv *env, jclass c, jlong h) {
    (void)env; (void)c;
    asr_t *a = (asr_t *)(intptr_t)h;
    if (!a) return;
    tinyasr_session_free(a->session);
    tinyasr_free(a->models);
    free(a);
}
