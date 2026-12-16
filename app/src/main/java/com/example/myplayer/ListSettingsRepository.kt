package com.example.myplayer

import android.content.Context
import android.content.SharedPreferences

internal object ListSettingsDefaults {
    const val CONTENT_MODE = "文件"
    const val LAYOUT_MODE = "列表"
    const val SORT_MODE = SORT_TITLE
    const val SHOW_LOCAL_HISTORY = true
    const val RESPECT_NOMEDIA = true
    const val SUBTITLE_AUTO_LOAD = true
}

/**
 * Typed access to list, library-view and subtitle-folder preferences.
 * Persisted file names and key strings remain owned by PreferenceKeys.
 */
internal class ListSettingsRepository(context: Context) {
    private val list: SharedPreferences =
        context.getSharedPreferences(PreferenceFiles.LIST_SETTINGS, Context.MODE_PRIVATE)
    private val library: SharedPreferences =
        context.getSharedPreferences(PreferenceFiles.MEDIA_LIBRARY, Context.MODE_PRIVATE)
    private val subtitles: SharedPreferences =
        context.getSharedPreferences(PreferenceFiles.SUBTITLE_FOLDERS, Context.MODE_PRIVATE)

    fun scrollToLastPlayed(): Boolean =
        list.getBoolean(PreferenceKeys.SCROLL_TO_LAST_PLAYED, false)

    fun setScrollToLastPlayed(value: Boolean) =
        list.edit().putBoolean(PreferenceKeys.SCROLL_TO_LAST_PLAYED, value).apply()

    fun thumbnailSelect(): Boolean =
        list.getBoolean(PreferenceKeys.THUMBNAIL_SELECT, false)

    fun setThumbnailSelect(value: Boolean) =
        list.edit().putBoolean(PreferenceKeys.THUMBNAIL_SELECT, value).apply()

    fun showLocalHistory(): Boolean =
        list.getBoolean(PreferenceKeys.SHOW_LOCAL_HISTORY, ListSettingsDefaults.SHOW_LOCAL_HISTORY)

    fun setShowLocalHistory(value: Boolean) =
        list.edit().putBoolean(PreferenceKeys.SHOW_LOCAL_HISTORY, value).apply()

    fun newLabelDays(): Int = list.getInt(PreferenceKeys.NEW_LABEL_DAYS, 0)

    fun setNewLabelDays(value: Int) =
        list.edit().putInt(PreferenceKeys.NEW_LABEL_DAYS, value.coerceAtLeast(0)).apply()

    fun respectNoMedia(): Boolean = list.getBoolean(PreferenceKeys.RESPECT_NOMEDIA, ListSettingsDefaults.RESPECT_NOMEDIA)

    fun setRespectNoMedia(value: Boolean) =
        list.edit().putBoolean(PreferenceKeys.RESPECT_NOMEDIA, value).apply()

    fun subtitleFolderCount(): Int =
        subtitles.getStringSet(PreferenceKeys.FOLDERS, emptySet())?.size ?: 0

    fun subtitleAutoLoad(): Boolean = subtitles.getBoolean(PreferenceKeys.AUTO_LOAD, ListSettingsDefaults.SUBTITLE_AUTO_LOAD)

    fun setSubtitleAutoLoad(value: Boolean) =
        subtitles.edit().putBoolean(PreferenceKeys.AUTO_LOAD, value).apply()

    fun contentMode(): String =
        library.getString(PreferenceKeys.CONTENT_MODE, ListSettingsDefaults.CONTENT_MODE)
            ?.takeIf { it == ListSettingsDefaults.CONTENT_MODE || it == "文件夹" } ?: ListSettingsDefaults.CONTENT_MODE

    fun setContentMode(value: String) =
        library.edit().putString(PreferenceKeys.CONTENT_MODE, value).apply()

    fun layoutMode(): String =
        library.getString(PreferenceKeys.VIEW_MODE, ListSettingsDefaults.LAYOUT_MODE) ?: ListSettingsDefaults.LAYOUT_MODE

    fun setLayoutMode(value: String) =
        library.edit().putString(PreferenceKeys.VIEW_MODE, value).apply()

    fun sortMode(): String =
        library.getString(PreferenceKeys.SORT_MODE, ListSettingsDefaults.SORT_MODE)
            ?.takeIf { it == SORT_TITLE || it == SORT_DATE || it == SORT_LENGTH } ?: ListSettingsDefaults.SORT_MODE

    fun sortAscending(mode: String = sortMode()): Boolean =
        library.getBoolean(PreferenceKeys.SORT_ASCENDING, defaultSortAscending(mode))

    fun setSort(mode: String, ascending: Boolean) {
        library.edit()
            .putString(PreferenceKeys.SORT_MODE, mode)
            .putBoolean(PreferenceKeys.SORT_ASCENDING, ascending)
            .apply()
    }

    fun expandedFolders(): Set<String> =
        library.getStringSet(PreferenceKeys.EXPANDED_FOLDERS, emptySet())?.toSet() ?: emptySet()

    fun setExpandedFolders(value: Set<String>) =
        library.edit().putStringSet(PreferenceKeys.EXPANDED_FOLDERS, value.toSet()).apply()

    fun fileScrollIndex(): Int = library.getInt(PreferenceKeys.FILE_SCROLL_INDEX, 0)

    fun fileScrollOffset(): Int = library.getInt(PreferenceKeys.FILE_SCROLL_OFFSET, 0)

    fun setFileScrollPosition(index: Int, offset: Int) {
        library.edit()
            .putInt(PreferenceKeys.FILE_SCROLL_INDEX, index.coerceAtLeast(0))
            .putInt(PreferenceKeys.FILE_SCROLL_OFFSET, offset.coerceAtLeast(0))
            .apply()
    }
}
