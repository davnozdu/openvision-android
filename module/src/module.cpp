// Loads hook.dex into ChatGPT, and as root starts the feed of the glasses when ChatGPT opens the camera.
#include <sys/types.h>
#include "zygisk.hpp"
#include <android/log.h>
#include <android/native_window_jni.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <string>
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

class OchkiCamera : public zygisk::ModuleBase {
    zygisk::Api* api = nullptr;
    JNIEnv* env = nullptr;
    std::string dex;
    int root = -1;

public:
    void onLoad(zygisk::Api* a, JNIEnv* e) override { api = a; env = e; }
    void preServerSpecialize(zygisk::ServerSpecializeArgs*) override { api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY); }

    void preAppSpecialize(zygisk::AppSpecializeArgs* args) override {
        bool ours = false;
        if (args->nice_name) {
            const char* name = env->GetStringUTFChars(args->nice_name, nullptr);
            if (name) { ours = !strcmp(name, "com.openai.chatgpt"); env->ReleaseStringUTFChars(args->nice_name, name); }
        }
        if (ours) {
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
                root = api->connectCompanion();
                if (root >= 0 && !api->exemptFd(root)) { close(root); root = -1; }
            }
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
        env->CallStaticVoidMethod(hook, env->GetStaticMethodID(hook, "install", "(I)V"), root);
        return clear(env, "install");
    }
};

// Root side: one byte asks for the feed, the answer is the password for it.
static void companion(int client) {
    char ask;
    while (read(client, &ask, 1) == 1) {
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
