#include <jni.h>
#include <android/native_window_jni.h>
#include <mpv/client.h>
extern "C" {
#include <libavcodec/jni.h>
}
#include <android/log.h>
#include <mutex>
#include <thread>
#include <atomic>
#include <clocale>
#include <cstdint>
#include <cstdio>
#include <ctime>
#include <cstring>
#include <string>
#include <vector>
#include <sys/stat.h>
#include <dirent.h>
#include <fstream>
#include <sstream>

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "MyPlayerMPV", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "MyPlayerMPV", __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "MyPlayerMPV", __VA_ARGS__)

static JavaVM *g_vm = nullptr;
static mpv_handle *g_mpv = nullptr;
static jobject g_context = nullptr;
static jobject g_surface = nullptr;
// Global ref to the owning MpvPlayer instance, used only to deliver the
// EOF callback from the native event thread. Never touched from Java UI code.
static jobject g_player = nullptr;
static std::mutex g_mutex;

// 调试模式：最近的 mpv 日志环形缓冲（应用内调试页读取），与 logcat 同源
static std::mutex g_logMutex;
static std::vector<std::string> g_recentLogs;
static std::string g_lastError;

static void appendRecentLog(const std::string &line) {
    std::lock_guard<std::mutex> lock(g_logMutex);
    g_recentLogs.push_back(line);
    if (g_recentLogs.size() > 200) g_recentLogs.erase(g_recentLogs.begin());
}

// Native mpv event loop (O-17/O-18). Runs on its own thread, never touches
// Java UI objects directly and never takes g_mutex: it only calls
// mpv_wait_event on the handle captured at thread start and, on EOF,
// attaches to the JVM to invoke MpvPlayer.onNativeEofReached().
static std::thread g_eventThread;
static std::atomic<bool> g_eventLoopRunning{false};


static void mkdirs(const char *path) {
    if (!path || !*path) return;
    std::string current;
    for (const char *p = path; *p; ++p) {
        current += *p;
        if (*p == '/' && current.size() > 1) {
            mkdir(current.c_str(), 0755);
        }
    }
    mkdir(path, 0755);
}

// 这版 libmpv 自带 CA 包已过期，https 全部 TLS 验证失败（2026-12-12 调试日志实测）。
// 把安卓系统 CA 证书拼成一个 PEM 包喂给 tls-ca-file，验证照常做，不关 tls-verify。
// Reuse a valid bundle for 24 hours. Android updates system trust stores independently;
// a short TTL avoids rebuilding hundreds of PEM files on every player session while
// still picking up certificate-store changes promptly.
static bool isFreshCaBundle(const std::string &path) {
    struct stat info{};
    if (stat(path.c_str(), &info) != 0 || !S_ISREG(info.st_mode) || info.st_size < 128) return false;
    const std::time_t now = std::time(nullptr);
    if (info.st_mtime > now || now - info.st_mtime > 24 * 60 * 60) return false;
    std::ifstream in(path, std::ios::binary);
    if (!in) return false;
    std::string prefix(4096, '\0');
    in.read(prefix.data(), static_cast<std::streamsize>(prefix.size()));
    prefix.resize(static_cast<size_t>(in.gcount()));
    return prefix.find("BEGIN CERTIFICATE") != std::string::npos;
}

static std::mutex g_caBundleMutex;

static std::string buildSystemCaBundle(const std::string &outPath) {
    std::lock_guard<std::mutex> lock(g_caBundleMutex);
    if (isFreshCaBundle(outPath)) return outPath;

    const char *dirs[] = {"/system/etc/security/cacerts",
                          "/apex/com.android.conscrypt/cacerts"};
    const std::string tempPath = outPath + ".tmp";
    std::ofstream out(tempPath, std::ios::binary | std::ios::trunc);
    if (!out) return "";
    int count = 0;
    for (const char *dirPath : dirs) {
        DIR *dir = opendir(dirPath);
        if (!dir) continue;
        while (dirent *entry = readdir(dir)) {
            if (entry->d_name[0] == '.') continue;
            std::ifstream in(std::string(dirPath) + "/" + entry->d_name, std::ios::binary);
            if (!in) continue;
            std::stringstream buffer;
            buffer << in.rdbuf();
            std::string content = buffer.str();
            if (content.find("BEGIN CERTIFICATE") == std::string::npos) continue;
            out << content;
            if (content.empty() || content.back() != '\n') out << '\n';
            count++;
        }
        closedir(dir);
        if (count > 0) break;
    }
    out.close();
    if (count == 0 || !out) {
        std::remove(tempPath.c_str());
        return "";
    }
    // Publish atomically so a process interruption cannot leave a partial PEM bundle.
    if (std::rename(tempPath.c_str(), outPath.c_str()) != 0) {
        std::remove(tempPath.c_str());
        return isFreshCaBundle(outPath) ? outPath : "";
    }
    return outPath;
}

static std::string filesDirPath(JNIEnv *env, jobject context) {
    jclass cls = env->GetObjectClass(context);
    if (!cls) return "";
    jmethodID getFilesDir = env->GetMethodID(cls, "getFilesDir", "()Ljava/io/File;");
    jobject file = getFilesDir ? env->CallObjectMethod(context, getFilesDir) : nullptr;
    std::string path;
    if (file) {
        jclass fileCls = env->GetObjectClass(file);
        jmethodID getPath = fileCls ? env->GetMethodID(fileCls, "getAbsolutePath", "()Ljava/lang/String;") : nullptr;
        auto str = getPath ? static_cast<jstring>(env->CallObjectMethod(file, getPath)) : nullptr;
        if (str) {
            const char *chars = env->GetStringUTFChars(str, nullptr);
            if (chars) {
                path = chars;
                env->ReleaseStringUTFChars(str, chars);
            }
            env->DeleteLocalRef(str);
        }
        if (fileCls) env->DeleteLocalRef(fileCls);
        env->DeleteLocalRef(file);
    }
    env->DeleteLocalRef(cls);
    if (env->ExceptionCheck()) env->ExceptionClear();
    return path;
}

// App 启动时后台预拼 CA 证书包，播放页同步 initialize 时直接命中缓存不卡主线程
extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativePrepareCaBundle(JNIEnv *env, jobject, jobject context) {
    std::string filesDir = filesDirPath(env, context);
    if (!filesDir.empty()) buildSystemCaBundle(filesDir + "/ca-bundle.pem");
}

static void handleLogMessage(mpv_event_log_message *msg) {
    if (!msg || !msg->text) return;
    int prio = ANDROID_LOG_DEBUG;
    if (msg->level) {
        std::string level = msg->level;
        if (level == "fatal" || level == "error") prio = ANDROID_LOG_ERROR;
        else if (level == "warn") prio = ANDROID_LOG_WARN;
        else if (level == "info") prio = ANDROID_LOG_INFO;
        else if (level == "verbose") prio = ANDROID_LOG_VERBOSE;
    }
    std::string text = msg->text;
    while (!text.empty() && (text.back() == '\n' || text.back() == '\r')) text.pop_back();
    __android_log_print(prio, "MyPlayerMPV", "[%s] %s",
                        msg->prefix ? msg->prefix : "mpv", text.c_str());
    appendRecentLog(std::string("[") + (msg->level ? msg->level : "?") + "][" +
                    (msg->prefix ? msg->prefix : "mpv") + "] " + text);
    if (prio == ANDROID_LOG_ERROR) {
        std::lock_guard<std::mutex> lock(g_logMutex);
        g_lastError = text;
    }
}

// Dispatch native mpv events to the Kotlin wrapper on the main thread.
static void notifyPlayerCallback(const char *methodName) {
    if (!g_vm || !g_player) return;
    JNIEnv *env = nullptr;
    bool attached = false;
    if (g_vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (g_vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
            LOGE("failed to attach event thread to JVM for %s callback", methodName);
            return;
        }
        attached = true;
    }
    jclass cls = env->GetObjectClass(g_player);
    if (cls) {
        jmethodID mid = env->GetMethodID(cls, methodName, "()V");
        if (mid) {
            env->CallVoidMethod(g_player, mid);
            if (env->ExceptionCheck()) {
                LOGE("exception in %s callback", methodName);
                env->ExceptionClear();
            }
        } else {
            LOGE("MpvPlayer.%s()V not found", methodName);
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
        env->DeleteLocalRef(cls);
    }
    if (attached) g_vm->DetachCurrentThread();
}

static void notifyEofReached() { notifyPlayerCallback("onNativeEofReached"); }
static void notifyFileLoaded() { notifyPlayerCallback("onNativeFileLoaded"); }

static void eventLoop(mpv_handle *handle) {
    while (g_eventLoopRunning.load()) {
        mpv_event *event = mpv_wait_event(handle, 1.0);
        if (!event) continue;
        switch (event->event_id) {
            case MPV_EVENT_SHUTDOWN:
                return;
            case MPV_EVENT_LOG_MESSAGE:
                handleLogMessage(static_cast<mpv_event_log_message *>(event->data));
                break;
            case MPV_EVENT_FILE_LOADED:
                LOGI("file loaded");
                notifyFileLoaded();
                break;
            case MPV_EVENT_END_FILE: {
                auto *endFile = static_cast<mpv_event_end_file *>(event->data);
                if (endFile && endFile->reason == MPV_END_FILE_REASON_EOF) {
                    LOGI("end of file reached");
                    notifyEofReached();
                } else if (endFile && endFile->reason == MPV_END_FILE_REASON_ERROR) {
                    std::string message = std::string("load failed: ") + mpv_error_string(endFile->error);
                    LOGE("%s", message.c_str());
                    appendRecentLog("[error][player] " + message);
                    std::lock_guard<std::mutex> lock(g_logMutex);
                    g_lastError = message;
                }
                break;
            }
            default:
                break;
        }
    }
}

// Caller must hold g_mutex. Stops the event loop, destroys the mpv handle
// and drops all global refs. Safe to call when nothing was created yet.
// The event thread never takes g_mutex, so joining it here cannot deadlock.
// Order matters: wake the event thread out of mpv_wait_event and join it
// BEFORE destroying the handle. Destroying first aborts: the thread is
// parked in pthread_cond_timedwait inside mpv_wait_event and re-locks a
// mutex mpv already destroyed (FORTIFY "pthread_mutex_lock called on a
// destroyed mutex"; 6 identical crashes 2026-12-08/09, incl. v0.1.2).
static void destroyMpvLocked(JNIEnv *env) {
    g_eventLoopRunning.store(false);
    if (g_mpv) {
        // mpv_wakeup is thread-safe and makes the blocked mpv_wait_event
        // return at once; the loop then sees g_eventLoopRunning == false
        // and exits. If the thread has not entered the wait yet, the
        // 1.0 s wait timeout bounds the join below.
        mpv_wakeup(g_mpv);
    }
    if (g_eventThread.joinable()) g_eventThread.join();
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
    if (g_player) {
        env->DeleteGlobalRef(g_player);
        g_player = nullptr;
    }
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeCreate(JNIEnv *env, jobject thiz, jobject context) {
    std::lock_guard<std::mutex> lock(g_mutex);
    // O-28: a second MpvPlayer must not silently no-op on the stale handle.
    // Tear the old handle down first, then build a fresh one.
    if (g_mpv) {
        LOGI("nativeCreate called while a handle exists; destroying the old handle first");
        destroyMpvLocked(env);
    }

    setlocale(LC_NUMERIC, "C");
    if (g_vm) av_jni_set_java_vm(g_vm, nullptr);
    if (g_context) env->DeleteGlobalRef(g_context);
    g_context = env->NewGlobalRef(context);
    if (g_context) av_jni_set_android_app_ctx(g_context, nullptr);
    if (g_player) env->DeleteGlobalRef(g_player);
    g_player = env->NewGlobalRef(thiz);

    g_mpv = mpv_create();
    if (!g_mpv) {
        LOGE("mpv_create failed");
        destroyMpvLocked(env);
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
    // 网络播放：开缓存并带浏览器 UA，提高直链拉流成功率
    mpv_set_option_string(g_mpv, "cache", "yes");
    mpv_set_option_string(g_mpv, "demuxer-max-bytes", "64MiB");
    mpv_set_option_string(g_mpv, "user-agent",
                          "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
    // 关掉 youtube-dl 兜底（手机上没有，失败只刷日志还拖慢报错）
    mpv_set_option_string(g_mpv, "ytdl", "no");
    // 系统 CA 证书包（见 buildSystemCaBundle 说明）
    {
        std::string filesDir = filesDirPath(env, context);
        if (!filesDir.empty()) {
            std::string bundle = buildSystemCaBundle(filesDir + "/ca-bundle.pem");
            if (!bundle.empty()) {
                mpv_set_option_string(g_mpv, "tls-ca-file", bundle.c_str());
            } else {
                LOGE("system CA bundle build failed; https may fail TLS verification");
            }
        }
    }
    // Screenshot target (PlayerScreen issues the "screenshot" command):
    // /storage/emulated/0/Pictures/MyPlayer, created here if missing.
    // 截图实际走 screenshotToFile+MediaStore；默认目录用应用私有 filesDir，
    // 不再硬编码外部路径 mkdirs（无所有文件权限时必然失败）
    {
        std::string filesDir = filesDirPath(env, context);
        if (!filesDir.empty()) {
            std::string shotDir = filesDir + "/screenshots";
            mkdirs(shotDir.c_str());
            mpv_set_option_string(g_mpv, "screenshot-directory", shotDir.c_str());
        }
    }

    int result = mpv_initialize(g_mpv);
    if (result < 0) {
        LOGE("mpv_initialize failed: %s", mpv_error_string(result));
        destroyMpvLocked(env);
        return JNI_FALSE;
    }

    // O-17: route mpv's own log (decode/VO errors included) to logcat and
    // start the event loop that also delivers EOF (O-18).
    {
        std::lock_guard<std::mutex> logLock(g_logMutex);
        g_recentLogs.clear();
        g_lastError.clear();
    }
    // 注意：这里只接受级别名（"info"），"all=info" 是 msg-level 选项的格式，
    // 传错会 invalid parameter，mpv 日志一条都接不出来（2026-12-12 实测）。
    int logResult = mpv_request_log_messages(g_mpv, "info");
    if (logResult < 0) {
        LOGE("mpv_request_log_messages failed: %s", mpv_error_string(logResult));
    }
    g_eventLoopRunning.store(true);
    g_eventThread = std::thread(eventLoop, g_mpv);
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
    if (!surface) return;
    g_surface = env->NewGlobalRef(surface);
    if (!g_surface) {
        LOGE("unable to retain Android Surface");
        return;
    }
    mpv_set_option_string(g_mpv, "force-window", "yes");
    // O-29: re-attaching the GPU video output can fail transiently (the old
    // VO may still be tearing down). Retry once instead of leaving vo=null,
    // which would strand playback as audio-only with no picture.
    bool attached = false;
    for (int attempt = 0; attempt < 2 && !attached; ++attempt) {
        int64_t wid = reinterpret_cast<intptr_t>(g_surface);
        int widResult = mpv_set_option(g_mpv, "wid", MPV_FORMAT_INT64, &wid);
        if (widResult < 0) {
            LOGE("setting Android surface failed (attempt %d): %s", attempt + 1, mpv_error_string(widResult));
            continue;
        }
        int voResult = mpv_set_property_string(g_mpv, "vo", "gpu");
        if (voResult < 0) {
            LOGE("reattaching GPU video output failed (attempt %d): %s", attempt + 1, mpv_error_string(voResult));
            mpv_set_property_string(g_mpv, "vo", "null");
            continue;
        }
        attached = true;
    }
    if (!attached) {
        LOGE("video output reattach failed after 2 attempts; playback continues audio-only until the next surface change");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeLoad(JNIEnv *env, jobject, jstring uri) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !uri) return;
    const char *value = env->GetStringUTFChars(uri, nullptr);
    if (!value) return;
    const char *args[] = {"loadfile", value, nullptr};
    int result = mpv_command(g_mpv, args);
    if (result < 0) LOGE("loadfile failed: %s", mpv_error_string(result));
    env->ReleaseStringUTFChars(uri, value);
}


extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeAddSubtitle(JNIEnv *env, jobject, jstring path) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !path) return JNI_FALSE;
    const char *value = env->GetStringUTFChars(path, nullptr);
    if (!value) return JNI_FALSE;
    const char *args[] = {"sub-add", value, "select", nullptr};
    int result = mpv_command(g_mpv, args);
    env->ReleaseStringUTFChars(path, value);
    if (result < 0) {
        LOGE("adding external subtitle failed: %s", mpv_error_string(result));
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

// Round-2: screenshot-to-file with an explicit path. The single-string
// nativeCommand cannot express a two-argument command, so this mirrors
// nativeAddSubtitle (args[] = {"screenshot-to-file", path, nullptr}).
extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeScreenshotToFile(JNIEnv *env, jobject, jstring path) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !path) return JNI_FALSE;
    const char *value = env->GetStringUTFChars(path, nullptr);
    if (!value) return JNI_FALSE;
    const char *args[] = {"screenshot-to-file", value, nullptr};
    int result = mpv_command(g_mpv, args);
    env->ReleaseStringUTFChars(path, value);
    if (result < 0) {
        LOGE("screenshot-to-file failed: %s", mpv_error_string(result));
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeLoadConfigFile(JNIEnv *env, jobject, jstring path) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !path) return JNI_FALSE;
    const char *value = env->GetStringUTFChars(path, nullptr);
    if (!value) return JNI_FALSE;
    int result = mpv_load_config_file(g_mpv, value);
    env->ReleaseStringUTFChars(path, value);
    if (result < 0) {
        LOGE("loading mpv config file failed: %s", mpv_error_string(result));
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeSetProperty(JNIEnv *env, jobject, jstring name, jstring value) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv || !name || !value) return;
    const char *property = env->GetStringUTFChars(name, nullptr);
    if (!property) return;
    const char *setting = env->GetStringUTFChars(value, nullptr);
    if (!setting) { env->ReleaseStringUTFChars(name, property); return; }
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
    if (!value) return;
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

// O-25: escape one string for embedding in a JSON string literal, so a
// '|' (or quote/backslash/newline) inside a track title cannot shift fields.
static std::string jsonEscape(const std::string &value) {
    std::string out;
    out.reserve(value.size() + 2);
    for (unsigned char c : value) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += static_cast<char>(c);
                }
        }
    }
    return out;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeGetTracks(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    jclass stringClass = env->FindClass("java/lang/String");
    if (!stringClass) return nullptr;
    if (!g_mpv) {
        jobjectArray empty = env->NewObjectArray(0, stringClass, nullptr);
        env->DeleteLocalRef(stringClass);
        return empty;
    }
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
            // O-25: one JSON array per row instead of '|'-joined fields.
            std::string row = "[\"" + jsonEscape(nodeString(id)) + "\",\"" +
                jsonEscape(nodeString(type)) + "\",\"" + jsonEscape(nodeString(title)) + "\",\"" +
                jsonEscape(nodeString(lang)) + "\",\"" + jsonEscape(nodeString(selected)) + "\"]";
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
    env->DeleteLocalRef(stringClass);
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
    if (!name) return -1.0;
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
    if (!name) return env->NewStringUTF("");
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
    destroyMpvLocked(env);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeGetRecentLogs(JNIEnv *env, jobject) {
    std::string joined;
    {
        std::lock_guard<std::mutex> lock(g_logMutex);
        for (const auto &line : g_recentLogs) {
            joined += line;
            joined += '\n';
        }
    }
    return env->NewStringUTF(joined.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeGetLastError(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g_logMutex);
    return env->NewStringUTF(g_lastError.c_str());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_myplayer_player_MpvPlayer_nativeGetPaused(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_mpv) return JNI_TRUE;
    int value = 1;
    int result = mpv_get_property(g_mpv, "pause", MPV_FORMAT_FLAG, &value);
    return result < 0 ? JNI_TRUE : (value ? JNI_TRUE : JNI_FALSE);
}
