package com.example.myplayer

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import android.util.Rational

// PiP 小窗按钮：安卓只支持最多 3 个自定义按钮（全屏/关闭是系统自带的，不占名额）。
// 三个按钮：上一曲、播放/暂停、下一曲；点按后发到 PlaybackService，再调回 PlayerScreen。
// 调用方须保证 SDK>=26（PiP 本身就是 26+）。
fun pipActionIntent(context: Context, action: String): PendingIntent {
    val intent = Intent(context, PlaybackService::class.java).setAction(action)
    return PendingIntent.getService(context, action.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

@RequiresApi(26)
fun buildPipParams(
    context: Context,
    aspectRatio: Rational,
    playing: Boolean,
    sourceRectHint: Rect? = null
): PictureInPictureParams {
    val builder = PictureInPictureParams.Builder().setAspectRatio(aspectRatio)
    if (sourceRectHint != null && !sourceRectHint.isEmpty) {
        builder.setSourceRectHint(sourceRectHint)
    }
    if (Build.VERSION.SDK_INT >= 26) {
        val actions = listOf(
            RemoteAction(
                Icon.createWithResource(context, android.R.drawable.ic_media_previous),
                context.getString(R.string.player_previous_track), context.getString(R.string.player_previous_track), pipActionIntent(context, PlaybackService.ACTION_PREV)
            ),
            RemoteAction(
                Icon.createWithResource(context, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
                if (playing) context.getString(R.string.player_pause) else context.getString(R.string.player_resume), if (playing) context.getString(R.string.player_pause) else context.getString(R.string.player_resume), pipActionIntent(context, PlaybackService.ACTION_TOGGLE)
            ),
            RemoteAction(
                Icon.createWithResource(context, android.R.drawable.ic_media_next),
                context.getString(R.string.player_next_track), context.getString(R.string.player_next_track), pipActionIntent(context, PlaybackService.ACTION_NEXT)
            )
        )
        builder.setActions(actions)
    }
    return builder.build()
}
