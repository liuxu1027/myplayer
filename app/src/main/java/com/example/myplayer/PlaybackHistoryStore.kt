package com.example.myplayer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists the current playback position and maintains the recent-playback list.
 *
 * The preference file and key literals are intentionally shared with existing
 * installs; changing them would require a migration.
 */
internal const val PLAYBACK_PROGRESS_PERSIST_INTERVAL_MS = 5_000L

internal fun shouldPersistPlaybackProgress(
    nowMs: Long,
    lastPersistMs: Long,
    intervalMs: Long = PLAYBACK_PROGRESS_PERSIST_INTERVAL_MS
): Boolean = nowMs - lastPersistMs >= intervalMs

/** Writes the current resume checkpoint without rebuilding the recent-items JSON list. */
internal fun persistPlaybackProgress(
    context: Context,
    uri: String,
    displayName: String,
    position: Float,
    duration: Float
) {
    if (position < 0f) return

    context.getSharedPreferences(
        PreferenceFiles.RECENT_PLAYBACK,
        Context.MODE_PRIVATE
    ).edit()
        .putString(PreferenceKeys.URI, uri)
        .putString(PreferenceKeys.NAME, displayName)
        .putFloat(PreferenceKeys.POSITION, position)
        .putFloat(PreferenceKeys.DURATION, duration)
        .apply()
}

/** Returns a saved resume position only when the checkpoint belongs to this URI. */
internal fun readPlaybackResumePosition(context: Context, uri: String): Float {
    val prefs = context.getSharedPreferences(
        PreferenceFiles.RECENT_PLAYBACK,
        Context.MODE_PRIVATE
    )
    return if (prefs.getString(PreferenceKeys.URI, null) == uri) {
        prefs.getFloat(PreferenceKeys.POSITION, 0f)
    } else {
        0f
    }
}

internal fun savePlaybackHistory(
    context: Context,
    uri: String,
    displayName: String,
    position: Float,
    duration: Float,
    updatedAt: Long = System.currentTimeMillis()
) {
    if (position <= 0f) return

    persistPlaybackProgress(context, uri, displayName, position, duration)

    val prefs = context.getSharedPreferences(
        PreferenceFiles.RECENT_PLAYBACK,
        Context.MODE_PRIVATE
    )
    val oldHistory = runCatching {
        JSONArray(prefs.getString(PreferenceKeys.ITEMS, "[]") ?: "[]")
    }.getOrDefault(JSONArray())

    val remainingEntries = (0 until oldHistory.length())
        .mapNotNull { oldHistory.optJSONObject(it) }
        .filter { it.optString("uri") != uri }
        .sortedByDescending { it.optLong("updated", 0L) }

    val newHistory = JSONArray().put(
        JSONObject()
            .put("uri", uri)
            .put("name", displayName)
            .put("position", position)
            .put("duration", duration)
            .put("updated", updatedAt)
    )
    remainingEntries.take(29).forEach { newHistory.put(it) }

    prefs.edit()
        .putString(PreferenceKeys.ITEMS, newHistory.toString())
        .apply()
}
