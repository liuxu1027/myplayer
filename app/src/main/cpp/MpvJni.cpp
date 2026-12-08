#include <jni.h>
#include <android/native_window_jni.h>
#include <mpv/client.h>
extern "C" {
#include <libavcodec/jni.h>
}
#include <android/log.h>
#include <mutex>
#include <clocale>
#include <cstdint>
#include <string>
#include <vector>

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "MyPlayerMPV", __VA_ARGS__)

static JavaVM *g_vm = nullptr;
static mpv_handle *g_mpv = nullptr;
static jobject g_context = nullptr;
static jobject g_surface = nullptr;
static std::mutex g_mutex;

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeCreate(JNIEnv *env, jobject, jobject context) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_mpv) return JNI_TRUE;

    setlocale(LC_NUMERIC, "C");
    if (g_vm) av_jni_set_java_vm(g_vm, nullptr);
    if (g_context) env->DeleteGlobalRef(g_context);
    g_context = env->NewGlobalRef(context);
    if (g_context) av_jni_set_android_app_ctx(g_context, nullptr);

    g_mpv = mpv_create();
    if (!g_mpv) {
        LOGE("mpv_create failed");
        return JNI_FALSE;
    }

    mpv_set_option_string(g_mpv, "config", "no");
    mpv_set_option_string(g_mpv, "terminal", "no");
    mpv_set_option_string(g_mpv, "msg-level", "all=warn");
    mpv_set_option_string(g_mpv, "vo", "gpu");
    mpv_set_option_string(g_mpv, "keepaspect", "yes");
    mpv_set_option_string(g_mpv, "panscan", "0");
    mpv_set_option_string(g_mpv, "force-window", "no");
    mpv_set_option_string(g_mpv, "hwdec", "auto-safe");
    mpv_set_option_string(g_mpv, "keep-open", "yes");
    mpv_set_option_string(g_mpv, "input-default-bindings", "no");
    mpv_set_option_string(g_mpv, "osc", "no");

    int result = mpv_initialize(g_mpv);
    if (result < 0) {
        LOGE("mpv_initialize failed: %s", mpv_error_string(result));
        mpv_terminate_destroy(g_mpv);
        g_mpv = nullptr;
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeSetSurface(JNIEnv *env, jobject, jobject surface) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv) return;
    if (g_surface) {
        // Detach the old Android Surface before dropping its global reference.
        mpv_set_property_string(g_mpv, "vo", "null");
        mpv_set_option_string(g_mpv, "force-window", "no");
        int64_t zero = 0;
        int detachResult = mpv_set_option(g_mpv, "wid", MPV_FORMAT_INT64, &zero);
        if (detachResult < 0) LOGE("detaching Android surface failed: %s", mpv_error_string(detachResult));
        env->DeleteGlobalRef(g_surface);
        g_surface = nullptr;
    }
    if (surface) {
        g_surface = env->NewGlobalRef(surface);
        if (!g_surface) {
            LOGE("unable to retain Android Surface");
            return;
        }
        mpv_set_option_string(g_mpv, "force-window", "yes");
        int64_t wid = reinterpret_cast<intptr_t>(g_surface);
        int result = mpv_set_option(g_mpv, "wid", MPV_FORMAT_INT64, &wid);
        if (result < 0) LOGE("setting Android surface failed: %s", mpv_error_string(result));
        int voResult = mpv_set_property_string(g_mpv, "vo", "gpu");
        if (voResult < 0) LOGE("reattaching GPU video output failed: %s", mpv_error_string(voResult));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeLoad(JNIEnv *env, jobject, jstring uri) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !uri) return;
    const char *value = env->GetStringUTFChars(uri, nullptr);
    const char *args[] = {"loadfile", value, nullptr};
    int result = mpv_command(g_mpv, args);
    if (result < 0) LOGE("loadfile failed: %s", mpv_error_string(result));
    env->ReleaseStringUTFChars(uri, value);
}


extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeAddSubtitle(JNIEnv *env, jobject, jstring path) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !path) return;
    const char *value = env->GetStringUTFChars(path, nullptr);
    const char *args[] = {"sub-add", value, "select", nullptr};
    int result = mpv_command(g_mpv, args);
    if (result < 0) LOGE("adding external subtitle failed: %s", mpv_error_string(result));
    env->ReleaseStringUTFChars(path, value);
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeSetProperty(JNIEnv *env, jobject, jstring name, jstring value) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !name || !value) return;
    const char *property = env->GetStringUTFChars(name, nullptr);
    const char *setting = env->GetStringUTFChars(value, nullptr);
    int result = mpv_set_property_string(g_mpv, property, setting);
    if (result < 0) LOGE("setting property %s failed: %s", property, mpv_error_string(result));
    env->ReleaseStringUTFChars(name, property);
    env->ReleaseStringUTFChars(value, setting);
}


extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeCommand(JNIEnv *env, jobject, jstring command) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !command) return;
    const char *value = env->GetStringUTFChars(command, nullptr);
    const char *args[] = {value, nullptr};
    int result = mpv_command(g_mpv, args);
    if (result < 0) LOGE("mpv command failed: %s", mpv_error_string(result));
    env->ReleaseStringUTFChars(command, value);
}

static const mpv_node *nodeMapGet(const mpv_node *node, const char *key) {
    if (!node || node->format != MPV_FORMAT_NODE_MAP || !node->u.list) return nullptr;
    for (int i = 0; i < node->u.list->num; ++i) {
        const char *entryKey = node->u.list->keys ? node->u.list->keys[i] : nullptr;
        if (entryKey && std::string(entryKey) == key) return &node->u.list->values[i];
    }
    return nullptr;
}

static std::string nodeString(const mpv_node *node) {
    if (!node) return "";
    if (node->format == MPV_FORMAT_STRING && node->u.string) return node->u.string;
    if (node->format == MPV_FORMAT_FLAG) return node->u.flag ? "1" : "0";
    if (node->format == MPV_FORMAT_INT64) return std::to_string(node->u.int64);
    return "";
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeGetTracks(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    jclass stringClass = env->FindClass("java/lang/String");
    if (!g_mpv) return env->NewObjectArray(0, stringClass, nullptr);
    mpv_node root{};
    int result = mpv_get_property(g_mpv, "track-list", MPV_FORMAT_NODE, &root);
    std::vector<std::string> rows;
    if (result >= 0 && root.format == MPV_FORMAT_NODE_ARRAY) {
        for (int i = 0; i < root.u.list->num; ++i) {
            const mpv_node *item = &root.u.list->values[i];
            if (item->format != MPV_FORMAT_NODE_MAP) continue;
            const mpv_node *id = nodeMapGet(item, "id");
            const mpv_node *type = nodeMapGet(item, "type");
            const mpv_node *title = nodeMapGet(item, "title");
            const mpv_node *lang = nodeMapGet(item, "lang");
            const mpv_node *selected = nodeMapGet(item, "selected");
            std::string row = nodeString(id) + "|" + nodeString(type) + "|" +
                nodeString(title) + "|" + nodeString(lang) + "|" + nodeString(selected);
            rows.push_back(row);
        }
    }
    mpv_free_node_contents(&root);
    jobjectArray output = env->NewObjectArray(static_cast<jsize>(rows.size()), stringClass, nullptr);
    for (jsize i = 0; i < static_cast<jsize>(rows.size()); ++i) {
        jstring value = env->NewStringUTF(rows[i].c_str());
        env->SetObjectArrayElement(output, i, value);
        env->DeleteLocalRef(value);
    }
    return output;
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeSetPaused(JNIEnv *, jobject, jboolean paused) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv) return;
    int value = paused == JNI_TRUE ? 1 : 0;
    mpv_set_property(g_mpv, "pause", MPV_FORMAT_FLAG, &value);
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeSeek(JNIEnv *, jobject, jdouble seconds) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv) return;
    double value = seconds;
    mpv_set_property(g_mpv, "time-pos", MPV_FORMAT_DOUBLE, &value);
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeGetDouble(JNIEnv *env, jobject, jstring property) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !property) return -1.0;
    const char *name = env->GetStringUTFChars(property, nullptr);
    double value = -1.0;
    int result = mpv_get_property(g_mpv, name, MPV_FORMAT_DOUBLE, &value);
    env->ReleaseStringUTFChars(property, name);
    return result < 0 ? -1.0 : value;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeGetString(JNIEnv *env, jobject, jstring property) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !property) return env->NewStringUTF("");
    const char *name = env->GetStringUTFChars(property, nullptr);
    char *value = nullptr;
    int result = mpv_get_property(g_mpv, name, MPV_FORMAT_STRING, &value);
    env->ReleaseStringUTFChars(property, name);
    if (result < 0 || !value) return env->NewStringUTF("");
    jstring output = env->NewStringUTF(value);
    mpv_free(value);
    return output;
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeDestroy(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_mpv) {
        mpv_terminate_destroy(g_mpv);
        g_mpv = nullptr;
    }
    if (g_surface) {
        env->DeleteGlobalRef(g_surface);
        g_surface = nullptr;
    }
    if (g_context) {
        env->DeleteGlobalRef(g_context);
        g_context = nullptr;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeGetPaused(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv) return JNI_TRUE;
    int value = 1;
    int result = mpv_get_property(g_mpv, "pause", MPV_FORMAT_FLAG, &value);
    return result < 0 ? JNI_TRUE : (value ? JNI_TRUE : JNI_FALSE);
}
