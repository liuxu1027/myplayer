package com.example.myplayer

data class LibraryMedia(
    val uri: String,
    val name: String,
    val folder: String,
    val mime: String,
    val duration: Long,
    val modified: Long = 0L,
    val size: Long = 0L,
    val width: Int = 0,
    val height: Int = 0
)

// 隐藏空间改名隐藏的记录：文件改成 .myhide 后媒体库不再收录，靠这份记录在隐藏空间里显示原名并播放/移出
internal const val HIDE_SUFFIX = ".myhide"

internal fun readPrivateRecords(prefs: android.content.SharedPreferences): List<LibraryMedia> {
    val raw = prefs.getString(PreferenceKeys.HIDDEN_RECORDS, null) ?: return emptyList()
    return runCatching {
        val array = org.json.JSONArray(raw)
        List(array.length()) { index ->
            val obj = array.getJSONObject(index)
            LibraryMedia(
                uri = obj.getString("uri"),
                name = obj.getString("name"),
                folder = obj.optString("folder"),
                mime = obj.optString("mime"),
                duration = obj.optLong("duration"),
                modified = obj.optLong("modified"),
                size = obj.optLong("size"),
                width = obj.optInt("width"),
                height = obj.optInt("height")
            )
        }
    }.getOrDefault(emptyList())
}

internal fun writePrivateRecords(prefs: android.content.SharedPreferences, records: List<LibraryMedia>) {
    val array = org.json.JSONArray()
    records.forEach { item ->
        array.put(org.json.JSONObject()
            .put("uri", item.uri).put("name", item.name).put("folder", item.folder)
            .put("mime", item.mime).put("duration", item.duration).put("modified", item.modified)
            .put("size", item.size).put("width", item.width).put("height", item.height))
    }
    prefs.edit().putString(PreferenceKeys.HIDDEN_RECORDS, array.toString()).apply()
}

