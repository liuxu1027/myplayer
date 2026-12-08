package com.example.myplayer.player

import android.content.Context
import android.view.Surface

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
    }

    private var initialized = false
    private var pendingSurface: Surface? = null

    private external fun nativeCreate(context: Context): Boolean
    private external fun nativeSetSurface(surface: Surface?)
    private external fun nativeLoad(uri: String)
    private external fun nativeAddSubtitle(path: String)
    private external fun nativeSetProperty(name: String, value: String)
    private external fun nativeGetTracks(): Array<String>
    private external fun nativeCommand(command: String)
    private external fun nativeSetPaused(paused: Boolean)
    private external fun nativeSeek(seconds: Double)
    private external fun nativeGetDouble(property: String): Double
    private external fun nativeGetString(property: String): String?
    private external fun nativeGetPaused(): Boolean
    private external fun nativeDestroy()

    fun initialize(context: Context): Boolean {
        if (initialized) return true
        initialized = nativeCreate(context.applicationContext)
        if (initialized) pendingSurface?.let { nativeSetSurface(it) }
        return initialized
    }

    fun setSurface(surface: Surface?) {
        pendingSurface = surface
        if (initialized) nativeSetSurface(surface)
    }

    fun addSubtitle(path: String) { if (initialized) nativeAddSubtitle(path) }

    fun play(uri: String) {
        check(initialized) { "libmpv is not initialized" }
        nativeLoad(uri)
    }

    fun setProperty(name: String, value: String) { if (initialized) nativeSetProperty(name, value) }
    fun command(command: String) { if (initialized) nativeCommand(command) }
    fun tracks(): List<MediaTrack> {
        if (!initialized) return emptyList()
        return nativeGetTracks().toList().mapNotNull { row ->
            val parts = row.split('|', limit = 5)
            if (parts.size < 5) null else MediaTrack(
                id = parts[0], type = parts[1], title = parts[2], language = parts[3], selected = parts[4] == "1"
            )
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

    fun release() {
        if (initialized) nativeDestroy()
        initialized = false
        pendingSurface = null
    }
}
