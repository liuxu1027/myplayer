package com.example.myplayer.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import org.json.JSONArray

data class MediaTrack(val id: String, val type: String, val title: String, val language: String, val selected: Boolean)

/**
 * Thin JNI wrapper around the pinned libmpv build.
 * All media operations are issued on the UI/controller thread.
 */
class MpvPlayer {
    companion object {
        init {
            System.loadLibrary("player")
        }
        // 底层 g_mpv 是全局单例，initialized 必须全局共享：
        // 切歌时新旧 MpvPlayer 实例交接，各自一份会状态对不上（长按倍速失效）
        @Volatile var globalInitialized = false
        @Volatile var owner: MpvPlayer? = null
    }

    private var initialized: Boolean
        get() = globalInitialized
        set(value) { globalInitialized = value }
    private var pendingSurface: Surface? = null

    /**
     * O-18: set by the UI layer; invoked on the main thread when the native
     * mpv event loop observes end-of-file (MPV_END_FILE_REASON_EOF).
     */
    var onEofReached: (() -> Unit)? = null
    var onFileLoaded: (() -> Unit)? = null

    private external fun nativeCreate(context: Context): Boolean
    private external fun nativePrepareCaBundle(context: Context)

    /** 后台预拼 CA 证书包（App 启动时调用），播放页同步初始化不卡。 */
    fun prepareCaBundle(context: Context) = nativePrepareCaBundle(context.applicationContext)
    private external fun nativeSetSurface(surface: Surface?)
    private external fun nativeLoad(uri: String)
    private external fun nativeAddSubtitle(path: String): Boolean
    private external fun nativeScreenshotToFile(path: String): Boolean
    private external fun nativeLoadConfigFile(path: String): Boolean
    private external fun nativeSetProperty(name: String, value: String)
    private external fun nativeGetTracks(): Array<String>
    private external fun nativeCommand(command: String)
    private external fun nativeSetPaused(paused: Boolean)
    private external fun nativeSeek(seconds: Double)
    private external fun nativeGetDouble(property: String): Double
    private external fun nativeGetString(property: String): String?
    private external fun nativeGetPaused(): Boolean
    private external fun nativeGetRecentLogs(): String
    private external fun nativeGetLastError(): String
    private external fun nativeDestroy()

    /**
     * Called from the native mpv event thread via JNI
     * (MpvJni.cpp notifyEofReached, signature "()V"). The native thread must
     * never touch UI state directly, so hop to the main thread here before
     * invoking [onEofReached].
     */
    @Suppress("unused")
    fun onNativeEofReached() {
        Handler(Looper.getMainLooper()).post { onEofReached?.invoke() }
    }

    /** Called by MPV_EVENT_FILE_LOADED; deliver the callback on the main thread. */
    @Suppress("unused")
    fun onNativeFileLoaded() {
        Handler(Looper.getMainLooper()).post { onFileLoaded?.invoke() }
    }

    fun initialize(context: Context): Boolean {
        owner = this
        if (initialized) return true
        initialized = nativeCreate(context.applicationContext)
        if (initialized) pendingSurface?.let { nativeSetSurface(it) }
        return initialized
    }

    fun setSurface(surface: Surface?) {
        pendingSurface = surface
        if (initialized) nativeSetSurface(surface)
    }

    /**
     * P0-2: returns true only when mpv's sub-add command succeeds
     * (mpv_command returns 0); false when not initialized or the file
     * cannot be added, so the UI can show "已加载" or a failure hint.
     */
    fun addSubtitle(path: String): Boolean = if (initialized) nativeAddSubtitle(path) else false

    /**
     * Round-2: saves the current frame to [path] via mpv's
     * screenshot-to-file command. Returns true only when mpv reports
     * success, so the UI can copy it into the public album or show an error.
     */
    fun screenshotToFile(path: String): Boolean = if (initialized) nativeScreenshotToFile(path) else false

    /**
     * Loads an mpv.conf at [path] via mpv_load_config_file. Returns true on
     * success. Call after [initialize]; the UI layer owns the file
     * (e.g. File(context.filesDir, "mpv.conf")).
     */
    fun loadConfigFile(path: String): Boolean = if (initialized) nativeLoadConfigFile(path) else false

    fun play(uri: String) {
        // 异步初始化期间可能被提前调用，未就绪直接忽略不崩
        if (!initialized) return
        nativeLoad(uri)
    }

    fun setProperty(name: String, value: String) { if (initialized) nativeSetProperty(name, value) }
    fun command(command: String) { if (initialized) nativeCommand(command) }
    fun tracks(): List<MediaTrack> {
        if (!initialized) return emptyList()
        // O-25: each row is a JSON array of 5 strings from nativeGetTracks,
        // so a '|' inside a track title can no longer shift the fields.
        return nativeGetTracks().toList().mapNotNull { row ->
            try {
                val arr = JSONArray(row)
                if (arr.length() < 5) null else MediaTrack(
                    id = arr.getString(0), type = arr.getString(1), title = arr.getString(2),
                    language = arr.getString(3), selected = arr.getString(4) == "1"
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    fun setPaused(paused: Boolean) {
        if (initialized) nativeSetPaused(paused)
    }

    fun seekTo(seconds: Double) {
        if (initialized) nativeSeek(seconds)
    }

    fun timePosition(): Double = if (initialized) nativeGetDouble("time-pos") else -1.0
    fun duration(): Double = if (initialized) nativeGetDouble("duration") else -1.0
    fun videoAspect(): Double = if (initialized) nativeGetDouble("video-params/aspect") else -1.0
    fun numericProperty(property: String): Double = if (initialized) nativeGetDouble(property) else -1.0
    fun stringProperty(property: String): String = if (initialized) nativeGetString(property).orEmpty() else ""
    fun isPaused(): Boolean = initialized && nativeGetPaused()

    /** 调试模式：最近的 mpv 日志（最多 200 行），与 logcat 同源。 */
    fun recentLogs(): String = if (initialized) nativeGetRecentLogs() else ""

    /** 最近一次 mpv 错误（加载失败等），没有则为空。 */
    fun lastError(): String = if (initialized) nativeGetLastError() else ""

    fun release() {
        // 切歌交接：旧实例的 release 不能清掉新实例的句柄/状态
        if (owner !== this) return
        owner = null
        // Clear callbacks before native teardown; already-posted main-thread
        // notifications then become harmless no-ops.
        onEofReached = null
        onFileLoaded = null
        if (initialized) nativeDestroy()
        initialized = false
        pendingSurface = null
    }
}
