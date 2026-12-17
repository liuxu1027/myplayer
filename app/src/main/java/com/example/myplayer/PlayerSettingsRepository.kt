package com.example.myplayer

import android.content.Context
import android.content.SharedPreferences

internal object PlayerSettingsDefaults {
    const val PLAYBACK_SPEED = 1f
    const val LONG_PRESS_SPEED = 2f
    const val THEME_MODE = THEME_DARK
}

/** Typed access to the player preference file; persisted names and keys stay unchanged. */
internal class PlayerSettingsRepository(context: Context) {
    private val preferences: SharedPreferences = context.getSharedPreferences(
        PreferenceFiles.PLAYER_SETTINGS,
        Context.MODE_PRIVATE
    )

    fun string(key: String, default: String? = null): String? =
        preferences.getString(key, default)

    fun setString(key: String, value: String) {
        preferences.edit().putString(key, value).apply()
    }

    fun boolean(key: String, default: Boolean = false): Boolean =
        preferences.getBoolean(key, default)

    fun setBoolean(key: String, value: Boolean) {
        preferences.edit().putBoolean(key, value).apply()
    }

    fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }

    fun themeMode(): String =
        normalizeThemeMode(string(THEME_PREF_KEY, PlayerSettingsDefaults.THEME_MODE))

    fun setThemeMode(value: String) = setString(THEME_PREF_KEY, normalizeThemeMode(value))

    fun playbackSpeed(): Float =
        normalizePlaybackSpeed(string(PreferenceKeys.SPEED, null))

    fun setPlaybackSpeed(value: Float) =
        setString(PreferenceKeys.SPEED, formatPlaybackSpeed(value))

    fun longPressSpeed(): Float =
        normalizeLongPressSpeed(string(PreferenceKeys.LONG_PRESS_SPEED, null))

    fun setLongPressSpeed(value: Float) =
        setString(PreferenceKeys.LONG_PRESS_SPEED, formatLongPressSpeed(value))
}

internal fun normalizeThemeMode(value: String?): String =
    if (value == THEME_LIGHT) THEME_LIGHT else THEME_DARK

internal fun normalizePlaybackSpeed(value: String?): Float =
    (value?.toFloatOrNull()?.takeIf { it.isFinite() } ?: PlayerSettingsDefaults.PLAYBACK_SPEED).coerceIn(0.5f, 3f)

internal fun normalizeLongPressSpeed(value: String?): Float =
    (value?.toFloatOrNull()?.takeIf { it.isFinite() } ?: PlayerSettingsDefaults.LONG_PRESS_SPEED).coerceIn(1.5f, 8f)

internal fun formatPlaybackSpeed(value: Float): String =
    String.format(java.util.Locale.US, "%.2f", value.coerceIn(0.5f, 3f)).trimEnd('0').trimEnd('.')

internal fun formatLongPressSpeed(value: Float): String =
    String.format(java.util.Locale.US, "%.1f", value.coerceIn(1.5f, 8f))
