package com.example.myplayer

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf

/**
 * Owns media visibility state and persisted folder/private-space rules.
 * Scanning and file operations remain in the app coordinator.
 */
internal class MediaLibraryVisibilityState(context: Context) {
    val libraryPrefs: SharedPreferences =
        context.getSharedPreferences(PreferenceFiles.MEDIA_LIBRARY, Context.MODE_PRIVATE)
    val privatePrefs: SharedPreferences =
        context.getSharedPreferences(PreferenceFiles.PRIVATE_SPACE, Context.MODE_PRIVATE)

    val hiddenFolders: MutableState<Set<String>> = mutableStateOf(
        libraryPrefs.getStringSet(PreferenceKeys.EXCLUDED_FOLDERS, emptySet())?.toSet() ?: emptySet()
    )
    val privateUris: MutableState<Set<String>> = mutableStateOf(
        privatePrefs.getStringSet(PreferenceKeys.HIDDEN_URIS, emptySet())?.toSet() ?: emptySet()
    )
    val privateRecords: MutableState<List<LibraryMedia>> = mutableStateOf(readPrivateRecords(privatePrefs))
    val removedFolders: MutableState<Set<String>> = mutableStateOf(
        libraryPrefs.getStringSet(PreferenceKeys.REMOVED_FOLDERS, emptySet())?.toSet() ?: emptySet()
    )
    val addedFolders: MutableState<Set<String>> = mutableStateOf(
        libraryPrefs.getStringSet(PreferenceKeys.ADDED_FOLDERS, emptySet())?.toSet() ?: emptySet()
    )
    val nomediaFolders: MutableState<Set<String>> = mutableStateOf(emptySet())

    fun filter(items: List<LibraryMedia>): List<LibraryMedia> {
        fun isUnder(folder: String, roots: Set<String>) =
            roots.any { folder == it || folder.startsWith("$it/") }
        val hidden = hiddenFolders.value
        val removed = removedFolders.value
        val noMedia = nomediaFolders.value
        val privateItems = privateUris.value
        return items.filter { item ->
            !isUnder(item.folder, hidden) &&
                !isUnder(item.folder, removed) &&
                item.folder !in noMedia &&
                item.uri !in privateItems
        }
    }

    fun setPrivate(uris: List<String>, hidden: Boolean) {
        val updated = if (hidden) privateUris.value + uris else privateUris.value - uris.toSet()
        privateUris.value = updated
        privatePrefs.edit().putStringSet(PreferenceKeys.HIDDEN_URIS, updated).apply()
    }

    fun setFolderHidden(folder: String, hidden: Boolean) {
        val updated = if (hidden) hiddenFolders.value + folder else hiddenFolders.value - folder
        hiddenFolders.value = updated
        libraryPrefs.edit().putStringSet(PreferenceKeys.EXCLUDED_FOLDERS, updated).apply()
    }

    fun removeFolder(folder: String) {
        val removed = removedFolders.value + folder
        val hidden = hiddenFolders.value - folder
        val added = addedFolders.value - folder
        removedFolders.value = removed
        hiddenFolders.value = hidden
        addedFolders.value = added
        libraryPrefs.edit()
            .putStringSet(PreferenceKeys.REMOVED_FOLDERS, removed)
            .putStringSet(PreferenceKeys.EXCLUDED_FOLDERS, hidden)
            .putStringSet(PreferenceKeys.ADDED_FOLDERS, added)
            .apply()
    }

    fun addFolder(folder: String) {
        val removed = removedFolders.value - folder
        val hidden = hiddenFolders.value - folder
        val added = addedFolders.value + folder
        removedFolders.value = removed
        hiddenFolders.value = hidden
        addedFolders.value = added
        libraryPrefs.edit()
            .putStringSet(PreferenceKeys.REMOVED_FOLDERS, removed)
            .putStringSet(PreferenceKeys.EXCLUDED_FOLDERS, hidden)
            .putStringSet(PreferenceKeys.ADDED_FOLDERS, added)
            .apply()
    }
}
