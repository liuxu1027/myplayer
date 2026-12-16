package com.example.myplayer

import android.content.Context
import android.provider.OpenableColumns

/** Resolves the visible media title independently from the playback composable. */
internal fun resolvePlayerDisplayName(context: Context, uri: String): String {
    var name = uri.substringAfterLast('/').substringBefore('?')
    runCatching {
        context.contentResolver.query(
            android.net.Uri.parse(uri),
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) name = cursor.getString(0) ?: name
        }
    }
    return name.removeSuffix(".myhide").ifBlank { "媒体播放" }
}
