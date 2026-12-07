package com.example.myplayer.player

import android.content.Context
import android.view.Surface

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
    private external fun nativeSetProperty(name: String, value: String)
    private external fun nativeSetPaused(paused: Boolean)
    private external fun nativeSeek(seconds: Double)
    private external fun nativeGetDouble(property: String): Double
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

    fun play(uri: String) {
        check(initialized) { "libmpv is not initialized" }
        nativeLoad(uri)
    }

    fun setProperty(name: String, value: String) { if (initialized) nativeSetProperty(name, value) }

    fun setPaused(paused: Boolean) {
        if (initialized) nativeSetPaused(paused)
    }

    fun seekTo(seconds: Double) {
        if (initialized) nativeSeek(seconds)
    }

    fun timePosition(): Double = if (initialized) nativeGetDouble("time-pos") else -1.0
    fun duration(): Double = if (initialized) nativeGetDouble("duration") else -1.0
    fun isPaused(): Boolean = initialized && nativeGetPaused()

    fun release() {
        if (initialized) nativeDestroy()
        initialized = false
        pendingSurface = null
    }
}
