package com.example.myplayer

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import com.example.myplayer.player.MpvPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves an mpv screenshot to the app's private staging directory, then publishes
 * it to Pictures/Screenshots through MediaStore.
 */
internal suspend fun savePlayerScreenshot(
    context: Context,
    player: MpvPlayer,
    format: String,
    template: String,
    videoBaseName: String,
    width: Int,
    height: Int
): String = withContext(Dispatchers.IO) {
    runCatching {
        val extension = when (format) {
            "jpg" -> "jpg"
            "webp" -> "webp"
            else -> "png"
        }
        val mimeType = when (format) {
            "jpg" -> "image/jpeg"
            "webp" -> "image/webp"
            else -> "image/png"
        }
        val directory = File(context.filesDir, "screenshots").apply { if (!exists()) mkdirs() }
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val stage = File(
            directory,
            "${expandShotTemplate(template, videoBaseName, width, height, timestamp)}.$extension"
        )
        if (!player.screenshotToFile(stage.absolutePath)) {
            return@runCatching "截屏失败：mpv 未能保存画面"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, stage.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Screenshots")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val collection = if (android.os.Build.VERSION.SDK_INT >= 29) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val destination = context.contentResolver.insert(collection, values)
            ?: return@runCatching "截屏失败：无法创建相册文件"
        context.contentResolver.openOutputStream(destination)?.use { output ->
            stage.inputStream().use { input -> input.copyTo(output) }
        } ?: return@runCatching "截屏失败：无法写入相册"

        if (android.os.Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.update(
                destination,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null
            )
        }
        stage.delete()
        "已保存到 Pictures/Screenshots/${stage.name}"
    }.getOrElse { error ->
        "截屏失败：${error.localizedMessage ?: error.javaClass.simpleName}"
    }
};
