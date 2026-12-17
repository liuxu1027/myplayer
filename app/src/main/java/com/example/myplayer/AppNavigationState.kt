package com.example.myplayer

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf

/** Owns app-level route and player-entry state, separate from screen rendering. */
internal class AppNavigationState(initialUri: String?) {
    val selectedTab: MutableState<String> = mutableStateOf("首页")
    val currentUri: MutableState<String?> = mutableStateOf(initialUri)
    val resumePositionMs: MutableState<Long> = mutableStateOf(0L)
    val currentQueue: MutableState<List<String>?> = mutableStateOf(null)

    fun play(uri: String, positionMs: Long = 0L, queue: List<String>? = null) {
        resumePositionMs.value = positionMs.coerceAtLeast(0L)
        currentUri.value = uri
        currentQueue.value = queue
    }

    fun closePlayer() {
        currentUri.value = null
        resumePositionMs.value = 0L
        currentQueue.value = null
    }
}
