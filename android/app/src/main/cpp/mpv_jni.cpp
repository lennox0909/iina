#include <jni.h>
#include <android/log.h>
#include <mpv/client.h>

extern "C" {
#include <libavcodec/jni.h>
}

#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#define LOG_TAG "IINA-MPV"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

JavaVM *g_vm = nullptr;

struct MpvContext {
    mpv_handle *mpv = nullptr;
    jobject surface_ref = nullptr;
    std::atomic<bool> running{false};
    std::thread event_thread;
    std::mutex mutex;
};

MpvContext *fromHandle(jlong handle) {
    return reinterpret_cast<MpvContext *>(handle);
}

void runEventLoop(MpvContext *ctx) {
    while (ctx->running.load()) {
        mpv_handle *h = ctx->mpv;
        if (!h) break;
        mpv_event *ev = mpv_wait_event(h, 0.25);
        if (!ev || ev->event_id == MPV_EVENT_NONE) continue;
        if (ev->event_id == MPV_EVENT_SHUTDOWN) break;
        if (ev->event_id == MPV_EVENT_LOG_MESSAGE) {
            auto *msg = static_cast<mpv_event_log_message *>(ev->data);
            if (msg && msg->text) {
                if (msg->log_level <= MPV_LOG_LEVEL_ERROR) {
                    LOGE("[%s] %s", msg->prefix ? msg->prefix : "mpv", msg->text);
                } else if (msg->log_level <= MPV_LOG_LEVEL_WARN) {
                    LOGW("[%s] %s", msg->prefix ? msg->prefix : "mpv", msg->text);
                } else {
                    LOGI("[%s] %s", msg->prefix ? msg->prefix : "mpv", msg->text);
                }
            }
        }
    }
}

} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_vm = vm;
    if (av_jni_set_java_vm(vm, nullptr) < 0) {
        LOGE("av_jni_set_java_vm failed");
    } else {
        LOGI("av_jni_set_java_vm succeeded");
    }
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_iina_android_mpv_MpvNative_nativeCreate(JNIEnv *env, jobject, jstring jconfigDir) {
    auto *ctx = new MpvContext();
    ctx->mpv = mpv_create();
    if (!ctx->mpv) {
        LOGE("mpv_create failed");
        delete ctx;
        return 0;
    }

    if (jconfigDir) {
        const char *configDir = env->GetStringUTFChars(jconfigDir, nullptr);
        if (configDir && configDir[0] != '\0') {
            mpv_set_option_string(ctx->mpv, "config", "yes");
            mpv_set_option_string(ctx->mpv, "config-dir", configDir);
        }
        env->ReleaseStringUTFChars(jconfigDir, configDir);
    }

    // IMPORTANT: Keep vo=null and force-window=no until an Android Surface (wid) is attached!
    // Otherwise vo_android_init() hits assert(vo->opts->WinID != 0) and aborts with SIGABRT.
    mpv_set_option_string(ctx->mpv, "vo", "null");
    mpv_set_option_string(ctx->mpv, "force-window", "no");
    mpv_set_option_string(ctx->mpv, "gpu-context", "android");
    mpv_set_option_string(ctx->mpv, "opengl-es", "yes");
    mpv_set_option_string(ctx->mpv, "hwdec", "mediacodec,mediacodec-copy");
    mpv_set_option_string(ctx->mpv, "hwdec-codecs", "all");
    mpv_set_option_string(ctx->mpv, "ao", "audiotrack,opensles");
    mpv_set_option_string(ctx->mpv, "keep-open", "yes");
    mpv_set_option_string(ctx->mpv, "save-position-on-quit", "no");
    mpv_set_option_string(ctx->mpv, "sub-auto", "fuzzy");
    mpv_set_option_string(ctx->mpv, "sub-font-provider", "none");
    mpv_set_option_string(ctx->mpv, "ytdl", "no");
    mpv_set_option_string(ctx->mpv, "terminal", "no");
    mpv_set_option_string(ctx->mpv, "cache", "yes");
    mpv_set_option_string(ctx->mpv, "demuxer-max-bytes", "64MiB");
    mpv_set_option_string(ctx->mpv, "demuxer-max-back-bytes", "32MiB");
    mpv_set_option_string(ctx->mpv, "network-timeout", "15");

    mpv_request_log_messages(ctx->mpv, "warn");

    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT jint JNICALL
Java_io_iina_android_mpv_MpvNative_nativeInitialize(JNIEnv *, jobject, jlong handle) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv) return MPV_ERROR_UNINITIALIZED;
    int res = mpv_initialize(ctx->mpv);
    if (res < 0) {
        LOGE("mpv_initialize failed: %s", mpv_error_string(res));
        return res;
    }
    ctx->running.store(true);
    ctx->event_thread = std::thread(runEventLoop, ctx);
    return res;
}

extern "C" JNIEXPORT void JNICALL
Java_io_iina_android_mpv_MpvNative_nativeDestroy(JNIEnv *env, jobject, jlong handle) {
    auto *ctx = fromHandle(handle);
    if (!ctx) return;

    ctx->running.store(false);
    if (ctx->mpv) {
        mpv_wakeup(ctx->mpv);
    }
    if (ctx->event_thread.joinable()) {
        ctx->event_thread.join();
    }

    {
        std::lock_guard<std::mutex> lock(ctx->mutex);
        if (ctx->mpv) {
            mpv_set_property_string(ctx->mpv, "vo", "null");
            mpv_set_property_string(ctx->mpv, "force-window", "no");
            int64_t wid = 0;
            mpv_set_option(ctx->mpv, "wid", MPV_FORMAT_INT64, &wid);
            mpv_terminate_destroy(ctx->mpv);
            ctx->mpv = nullptr;
        }
        if (ctx->surface_ref) {
            env->DeleteGlobalRef(ctx->surface_ref);
            ctx->surface_ref = nullptr;
        }
    }
    delete ctx;
}

extern "C" JNIEXPORT void JNICALL
Java_io_iina_android_mpv_MpvNative_nativeAttachSurface(
    JNIEnv *env, jobject, jlong handle, jobject surface
) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv || !surface) return;

    std::lock_guard<std::mutex> lock(ctx->mutex);
    if (ctx->surface_ref) {
        mpv_set_property_string(ctx->mpv, "vo", "null");
        env->DeleteGlobalRef(ctx->surface_ref);
        ctx->surface_ref = nullptr;
    }
    ctx->surface_ref = env->NewGlobalRef(surface);
    auto wid = static_cast<int64_t>(reinterpret_cast<intptr_t>(ctx->surface_ref));
    mpv_set_option(ctx->mpv, "wid", MPV_FORMAT_INT64, &wid);
    // Enable GPU VO only after a valid Surface wid is set
    mpv_set_property_string(ctx->mpv, "force-window", "yes");
    mpv_set_property_string(ctx->mpv, "vo", "gpu");
    LOGI("Attached Android Surface and enabled vo=gpu");
}

extern "C" JNIEXPORT void JNICALL
Java_io_iina_android_mpv_MpvNative_nativeDetachSurface(JNIEnv *env, jobject, jlong handle) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv) return;

    std::lock_guard<std::mutex> lock(ctx->mutex);
    // Disable VO before clearing wid so vo_android_uninit releases ANativeWindow safely
    mpv_set_property_string(ctx->mpv, "vo", "null");
    mpv_set_property_string(ctx->mpv, "force-window", "no");
    int64_t wid = 0;
    mpv_set_option(ctx->mpv, "wid", MPV_FORMAT_INT64, &wid);
    if (ctx->surface_ref) {
        env->DeleteGlobalRef(ctx->surface_ref);
        ctx->surface_ref = nullptr;
    }
    LOGI("Detached Android Surface");
}

extern "C" JNIEXPORT void JNICALL
Java_io_iina_android_mpv_MpvNative_nativeSetSurfaceSize(
    JNIEnv *, jobject, jlong handle, jint width, jint height
) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv || width <= 0 || height <= 0) return;

    std::string size = std::to_string(width) + "x" + std::to_string(height);
    mpv_set_property_string(ctx->mpv, "android-surface-size", size.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_io_iina_android_mpv_MpvNative_nativeCommand(
    JNIEnv *env, jobject, jlong handle, jobjectArray jargs
) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv || !jargs) return MPV_ERROR_INVALID_PARAMETER;

    jsize len = env->GetArrayLength(jargs);
    std::vector<const char *> args(len + 1, nullptr);
    std::vector<jstring> jstrings(len, nullptr);

    for (jsize i = 0; i < len; ++i) {
        jstrings[i] = static_cast<jstring>(env->GetObjectArrayElement(jargs, i));
        args[i] = env->GetStringUTFChars(jstrings[i], nullptr);
    }

    int res = mpv_command(ctx->mpv, args.data());

    for (jsize i = 0; i < len; ++i) {
        env->ReleaseStringUTFChars(jstrings[i], args[i]);
        env->DeleteLocalRef(jstrings[i]);
    }
    return res;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_iina_android_mpv_MpvNative_nativeSetPropertyString(
    JNIEnv *env, jobject, jlong handle, jstring jname, jstring jvalue
) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv) return MPV_ERROR_UNINITIALIZED;
    const char *name = env->GetStringUTFChars(jname, nullptr);
    const char *value = env->GetStringUTFChars(jvalue, nullptr);
    int res = mpv_set_property_string(ctx->mpv, name, value);
    env->ReleaseStringUTFChars(jname, name);
    env->ReleaseStringUTFChars(jvalue, value);
    return res;
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_iina_android_mpv_MpvNative_nativeGetPropertyString(
    JNIEnv *env, jobject, jlong handle, jstring jname
) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv) return nullptr;
    const char *name = env->GetStringUTFChars(jname, nullptr);
    char *val = mpv_get_property_string(ctx->mpv, name);
    env->ReleaseStringUTFChars(jname, name);
    if (!val) return nullptr;
    jstring result = env->NewStringUTF(val);
    mpv_free(val);
    return result;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_io_iina_android_mpv_MpvNative_nativeGetPropertyDouble(
    JNIEnv *env, jobject, jlong handle, jstring jname
) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv) return 0.0;
    const char *name = env->GetStringUTFChars(jname, nullptr);
    double val = 0.0;
    mpv_get_property(ctx->mpv, name, MPV_FORMAT_DOUBLE, &val);
    env->ReleaseStringUTFChars(jname, name);
    return val;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_iina_android_mpv_MpvNative_nativeSetPropertyDouble(
    JNIEnv *env, jobject, jlong handle, jstring jname, jdouble value
) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv) return MPV_ERROR_UNINITIALIZED;
    const char *name = env->GetStringUTFChars(jname, nullptr);
    double v = value;
    int res = mpv_set_property(ctx->mpv, name, MPV_FORMAT_DOUBLE, &v);
    env->ReleaseStringUTFChars(jname, name);
    return res;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_iina_android_mpv_MpvNative_nativeGetPropertyBoolean(
    JNIEnv *env, jobject, jlong handle, jstring jname
) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv) return JNI_FALSE;
    const char *name = env->GetStringUTFChars(jname, nullptr);
    int val = 0;
    mpv_get_property(ctx->mpv, name, MPV_FORMAT_FLAG, &val);
    env->ReleaseStringUTFChars(jname, name);
    return val ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_iina_android_mpv_MpvNative_nativeSetPropertyBoolean(
    JNIEnv *env, jobject, jlong handle, jstring jname, jboolean value
) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv) return MPV_ERROR_UNINITIALIZED;
    const char *name = env->GetStringUTFChars(jname, nullptr);
    int v = value ? 1 : 0;
    int res = mpv_set_property(ctx->mpv, name, MPV_FORMAT_FLAG, &v);
    env->ReleaseStringUTFChars(jname, name);
    return res;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_iina_android_mpv_MpvNative_nativeGetPropertyInt(
    JNIEnv *env, jobject, jlong handle, jstring jname
) {
    auto *ctx = fromHandle(handle);
    if (!ctx || !ctx->mpv) return 0;
    const char *name = env->GetStringUTFChars(jname, nullptr);
    int64_t val = 0;
    mpv_get_property(ctx->mpv, name, MPV_FORMAT_INT64, &val);
    env->ReleaseStringUTFChars(jname, name);
    return static_cast<jint>(val);
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_iina_android_mpv_MpvNative_nativeGetMpvVersion(JNIEnv *env, jobject) {
    unsigned long ver = mpv_client_api_version();
    std::string s = std::to_string(ver >> 16) + "." + std::to_string(ver & 0xFFFF);
    return env->NewStringUTF(s.c_str());
}
