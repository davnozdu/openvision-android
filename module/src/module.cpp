// Loads hook.dex into ChatGPT, and as root starts the feed of the glasses when ChatGPT opens the camera.
#include <sys/types.h>
#include "zygisk.hpp"
#include <algorithm>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <string>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "OchkiCamera", __VA_ARGS__)

static bool clear(JNIEnv* env, const char* step) {
    if (!env->ExceptionCheck()) return true;
    env->ExceptionDescribe();
    env->ExceptionClear();
    LOG("failed: %s", step);
    return false;
}

// The camera marks its buffers as turned by the sensor; the reader undoes exactly that turn.
static void setTransform(JNIEnv* env, jclass, jobject surface, jint transform) {
    ANativeWindow* w = ANativeWindow_fromSurface(env, surface);
    if (!w) return;
    ANativeWindow_setBuffersTransform(w, transform);
    ANativeWindow_release(w);
}

// The glasses' own app: not for the camera, but for its phrase «Hey Meta».
static const char* const META = "com.facebook.stella";
static const char* const PREFS = "/data/user/0/com.davnozdu.openvision/shared_prefs/settings.xml";

// Apps that may be offered the glasses at all; which of them really are is chosen in «Рая».
static bool known(const std::string& app) {
    return app == "com.openai.chatgpt" || app == "com.google.android.apps.bard" || app == "com.google.android.googlequicksearchbox" || app == META
        // Video calls.
        || app == "org.telegram.messenger" || app == "com.whatsapp" || app == "com.whatsapp.w4b" || app == "com.google.android.apps.tachyon" || app == "com.instagram.android";
}

class OchkiCamera : public zygisk::ModuleBase {
    zygisk::Api* api = nullptr;
    JNIEnv* env = nullptr;
    std::string dex;
    int root = -1;
    bool meta = false;

public:
    void onLoad(zygisk::Api* a, JNIEnv* e) override { api = a; env = e; }
    void preServerSpecialize(zygisk::ServerSpecializeArgs*) override { api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY); }

    void preAppSpecialize(zygisk::AppSpecializeArgs* args) override {
        std::string app;
        if (args->nice_name) {
            const char* name = env->GetStringUTFChars(args->nice_name, nullptr);
            if (name && !strncmp(name, META, strlen(META)) && strcmp(name, META)) { env->ReleaseStringUTFChars(args->nice_name, name); name = nullptr; }
            if (name) { app = name; app.resize(std::min(app.find(':'), app.size())); env->ReleaseStringUTFChars(args->nice_name, name); }
        }
        meta = app == META;
        if (known(app) && chosen(app)) {
            int dir = api->getModuleDir();
            int fd = dir < 0 ? -1 : openat(dir, "hook.dex", O_RDONLY | O_CLOEXEC);
            if (dir >= 0) close(dir);
            struct stat st{};
            if (fd >= 0 && !fstat(fd, &st)) {
                dex.resize(st.st_size);
                if (read(fd, dex.data(), dex.size()) != (ssize_t) dex.size()) dex.clear();
            }
            if (fd >= 0) close(fd);
            if (!dex.empty()) {
                if (!api->exemptFd(root)) { close(root); root = -1; }
            } else { close(root); root = -1; }
        }
        if (root < 0) api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs*) override {
        if (root < 0) return;
        env->PushLocalFrame(32);
        if (!load()) close(root);
        env->PopLocalFrame(nullptr);
    }

private:
    // Asks the root side, because this process may not read the settings of «Рая». Keeps the connection only for a yes.
    bool chosen(const std::string& app) {
        root = api->connectCompanion();
        if (root < 0) return false;
        unsigned char length = app.size();
        char answer = 'n';
        if (write(root, &length, 1) == 1 && write(root, app.data(), length) == length && read(root, &answer, 1) == 1 && answer == 'y') return true;
        close(root); root = -1;
        return false;
    }

    bool load() {
        // The hook reaches hidden parts of the camera framework by reflection.
        jclass vm = env->FindClass("dalvik/system/VMRuntime");
        if (!clear(env, "VMRuntime")) return false;
        jmethodID get = env->GetStaticMethodID(vm, "getRuntime", "()Ldalvik/system/VMRuntime;");
        if (!clear(env, "getRuntime")) return false;
        jmethodID exempt = env->GetMethodID(vm, "setHiddenApiExemptions", "([Ljava/lang/String;)V");
        if (!clear(env, "setHiddenApiExemptions")) return false;
        jobjectArray all = env->NewObjectArray(1, env->FindClass("java/lang/String"), env->NewStringUTF("L"));
        env->CallVoidMethod(env->CallStaticObjectMethod(vm, get), exempt, all);
        if (!clear(env, "exemption")) return false;

        jclass loaders = env->FindClass("java/lang/ClassLoader");
        jobject parent = env->CallStaticObjectMethod(loaders, env->GetStaticMethodID(loaders, "getSystemClassLoader", "()Ljava/lang/ClassLoader;"));
        if (!clear(env, "system loader")) return false;
        jbyteArray bytes = env->NewByteArray(dex.size());
        env->SetByteArrayRegion(bytes, 0, dex.size(), reinterpret_cast<const jbyte*>(dex.data()));
        jclass buffers = env->FindClass("java/nio/ByteBuffer");
        jobject buffer = env->CallStaticObjectMethod(buffers, env->GetStaticMethodID(buffers, "wrap", "([B)Ljava/nio/ByteBuffer;"), bytes);
        jclass memory = env->FindClass("dalvik/system/InMemoryDexClassLoader");
        jobject loader = env->NewObject(memory, env->GetMethodID(memory, "<init>", "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V"), buffer, parent);
        if (!clear(env, "dex")) return false;
        auto hook = (jclass) env->CallObjectMethod(loader, env->GetMethodID(loaders, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;"), env->NewStringUTF("ochki.Hook"));
        if (!clear(env, "hook class")) return false;
        JNINativeMethod native{"setTransform", "(Landroid/view/Surface;I)V", (void*) setTransform};
        env->RegisterNatives(hook, &native, 1);
        if (!clear(env, "natives")) return false;
        env->CallStaticVoidMethod(hook, env->GetStaticMethodID(hook, "install", "(IZ)V"), root, (jboolean) meta);
        return clear(env, "install");
    }
};

// Whether the settings of «Рая» give the phrase to somebody other than Meta. No word about it there means Gemini.
static bool phraseTaken() {
    FILE* prefs = fopen(PREFS, "re");
    if (!prefs) return false;
    char line[4096];
    bool meta = false;
    while (fgets(line, sizeof line, prefs)) meta |= strstr(line, "name=\"hey_meta\">player<") != nullptr;
    fclose(prefs);
    return !meta;
}

// Whether what the button of the glasses takes is fetched at once: yes, unless turned off.
static bool capturesWanted() {
    FILE* prefs = fopen(PREFS, "re");
    if (!prefs) return false;
    char line[8192];
    bool off = false;
    while (fgets(line, sizeof line, prefs)) off |= strstr(line, "name=\"take_captures\" value=\"false\"") != nullptr;
    fclose(prefs);
    return !off;
}

// Root side: one byte asks for the feed, the answer is the password for it; the bytes 'p' and 'i' ask about the phrase and the captures.
static void companion(int client) {
    unsigned char length;
    char name[256];
    if (read(client, &length, 1) != 1 || recv(client, name, length, MSG_WAITALL) != length) return;
    std::string app(name, length);
    // One package on a line; without the file, only ChatGPT.
    bool yes = false;
    if (FILE* list = fopen("/data/user/0/com.davnozdu.openvision/files/camera_apps", "re")) {
        char line[256];
        while (fgets(line, sizeof line, list)) { line[strcspn(line, "\n")] = 0; yes |= app == line; }
        fclose(list);
    } else yes = app == "com.openai.chatgpt" && !access("/data/user/0/com.davnozdu.openvision", F_OK);
    if (!known(app)) yes = false;
    if (app == META) yes = !access("/data/user/0/com.davnozdu.openvision", F_OK);
    if (write(client, yes ? "y" : "n", 1) != 1 || !yes) return;
    char ask;
    while (read(client, &ask, 1) == 1) {
        if (app == META) {
            if ((ask != 'p' && ask != 'i') || write(client, (ask == 'p' ? phraseTaken() : capturesWanted()) ? "y" : "n", 1) != 1) return;
            continue;
        }
        unsigned char random[16];
        int fd = open("/dev/urandom", O_RDONLY | O_CLOEXEC);
        bool ok = fd >= 0 && read(fd, random, sizeof random) == sizeof random;
        if (fd >= 0) close(fd);
        if (!ok) return;
        char token[33];
        for (int i = 0; i < 16; i++) snprintf(token + 2 * i, 3, "%02x", random[i]);
        std::string command = std::string("/system/bin/am start-foreground-service --user 0 -n com.davnozdu.openvision/.FeedService --es token ") + token + " >/dev/null 2>&1";
        int code = system(command.c_str());
        if (code != 0) LOG("feed not started: %d", code);
        if (write(client, token, 32) != 32) return;
    }
}

REGISTER_ZYGISK_MODULE(OchkiCamera)
REGISTER_ZYGISK_COMPANION(companion)
