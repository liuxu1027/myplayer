package com.example.myplayer

fun readSubtitleFolderUris(context: android.content.Context): List<String> {
    return context.getSharedPreferences(PreferenceFiles.SUBTITLE_FOLDERS, android.content.Context.MODE_PRIVATE)
        .getStringSet(PreferenceKeys.FOLDERS, emptySet())?.toList()?.sorted() ?: emptyList()
}

fun readSubtitleAutoLoad(context: android.content.Context): Boolean {
    return context.getSharedPreferences(PreferenceFiles.SUBTITLE_FOLDERS, android.content.Context.MODE_PRIVATE)
        .getBoolean(PreferenceKeys.AUTO_LOAD, true)
}

// 添加一个字幕文件夹：只认内置存储的子文件夹；返回 null 表示成功，否则返回要显示的错误
fun addSubtitleFolder(context: android.content.Context, treeUri: android.net.Uri): String? {
    val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return "无法读取文件夹"
    if (!docId.startsWith("primary:")) return "暂只支持内置存储文件夹"
    val relative = docId.removePrefix("primary:").trimEnd('/')
    if (relative.isEmpty()) return "请选择一个子文件夹"
    runCatching { context.contentResolver.takePersistableUriPermission(treeUri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }.onFailure { return "授权保存失败，请重试" }
    val prefs = context.getSharedPreferences(PreferenceFiles.SUBTITLE_FOLDERS, android.content.Context.MODE_PRIVATE)
    val set = prefs.getStringSet(PreferenceKeys.FOLDERS, emptySet())?.toMutableSet() ?: mutableSetOf()
    set += treeUri.toString()
    prefs.edit().putStringSet(PreferenceKeys.FOLDERS, set).apply()
    return null
}

fun removeSubtitleFolders(context: android.content.Context, uris: Set<String>) {
    val prefs = context.getSharedPreferences(PreferenceFiles.SUBTITLE_FOLDERS, android.content.Context.MODE_PRIVATE)
    val set = prefs.getStringSet(PreferenceKeys.FOLDERS, emptySet())?.toMutableSet() ?: mutableSetOf()
    set -= uris
    prefs.edit().putStringSet(PreferenceKeys.FOLDERS, set).apply()
    uris.forEach { uriStr ->
        runCatching {
            context.contentResolver.releasePersistableUriPermission(android.net.Uri.parse(uriStr), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

// 字幕文件夹在列表里显示的相对路径（tree URI 里取 primary: 后面的部分）
fun subtitleFolderLabel(treeUri: android.net.Uri): String {
    val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return treeUri.toString()
    return docId.removePrefix("primary:").trimEnd('/').ifBlank { "/" }
}

