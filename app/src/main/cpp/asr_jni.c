/* JNI for tinyasr (Zipformer en-ru-uk int4): one live session, fed from one thread. */
#define _GNU_SOURCE
#include <jni.h>
#include <fcntl.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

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

static const uint8_t *map_file(const char *path, size_t *len) {
    struct stat st;
    int fd = open(path, O_RDONLY);
    if (fd < 0) return NULL;
    void *p = MAP_FAILED;
    if (fstat(fd, &st) == 0 && st.st_size > 0) p = mmap(NULL, (size_t)st.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (p == MAP_FAILED) return NULL;
    *len = (size_t)st.st_size;
    return p;
}

JNIEXPORT jlong JNICALL
Java_com_davnozdu_openvision_speech_NativeAsr_nativeOpen(JNIEnv *env, jclass c, jstring model, jstring vad, jint threads) {
    (void)c;
    const char *mp = (*env)->GetStringUTFChars(env, model, NULL);
    const char *vp = (*env)->GetStringUTFChars(env, vad, NULL);
    size_t nm = 0, nv = 0;
    const uint8_t *m = mp ? map_file(mp, &nm) : NULL, *v = vp ? map_file(vp, &nv) : NULL;
    char err[256] = "cannot read the model files";
    asr_t *a = calloc(1, sizeof *a);
    if (a && m && v) a->models = tinyasr_load(m, nm, v, nv, err, sizeof err);
    if (m) munmap((void *)m, nm);
    if (v) munmap((void *)v, nv);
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

/* Drops everything heard so far and starts listening anew, Russian only. */
JNIEXPORT jboolean JNICALL
Java_com_davnozdu_openvision_speech_NativeAsr_nativeReset(JNIEnv *env, jclass c, jlong h, jstring lang) {
    (void)c;
    asr_t *a = (asr_t *)(intptr_t)h;
    if (!a) return JNI_FALSE;
    const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
    if (!l) return JNI_FALSE;
    tinyasr_session_free(a->session);
    /* Four guesses at a time instead of one: fast speech in noise is heard better, for 4 % more time. */
    a->session = tinyasr_session_new(a->models, l, NULL, mono, 4, 1);
    (*env)->ReleaseStringUTFChars(env, lang, l);
    return a->session ? JNI_TRUE : JNI_FALSE;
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
    if (!js) return NULL;
    jsize len = (jsize)strlen(js);
    if (len <= 2) return NULL; /* "[]" */
    jbyteArray out = (*env)->NewByteArray(env, len);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, len, (const jbyte *)js);
    return out;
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
