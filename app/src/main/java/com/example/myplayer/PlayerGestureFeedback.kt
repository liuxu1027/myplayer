package com.example.myplayer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Playback gesture feedback and seek-preview UI.
 *
 * Kept separate from PlayerScreen so the gesture state/seek logic can remain
 * in the player coordinator while its visual presentation stays isolated.
 */
@Composable
internal fun BoxScope.PlayerGestureFeedback(
    gestureHint: String,
    seekPreview: Float,
    scrubPreviewBitmap: android.graphics.Bitmap?,
    videoAspect: Float,
    duration: Float,
    scrubbing: Boolean,
    controlsVisible: Boolean,
    scrubPreviewTime: Float,
    maxWidth: Dp,
    accentColor: Color
) {
        if (gestureHint.isNotBlank()) {
            Column(
                Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.68f), RoundedCornerShape(18.dp)).padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (seekPreview >= 0f) {
                    val bitmap = scrubPreviewBitmap
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.width(220.dp).aspectRatio(videoAspect.coerceIn(0.5f, 2.4f)).clip(RoundedCornerShape(10.dp))
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                }
                Text(gestureHint, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                if (seekPreview >= 0f) {
                    Spacer(Modifier.height(10.dp))
                    // 细线进度条，与底部同款：3dp 线 + 主题色已播部分 + 小竖条滑块
                    val seekFrac = if (duration > 0f) (seekPreview / duration).coerceIn(0f, 1f) else 0f
                    Box(Modifier.width(220.dp).height(14.dp), contentAlignment = Alignment.CenterStart) {
                        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .42f)))
                        Box(Modifier.fillMaxWidth(seekFrac).height(3.dp).clip(RoundedCornerShape(2.dp)).background(accentColor))
                        Box(
                            Modifier.fillMaxWidth(seekFrac).height(14.dp),
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            Box(Modifier.size(4.dp, 14.dp).background(accentColor, RoundedCornerShape(2.dp)))
                        }
                    }
                    Text("${formatTime(seekPreview)} / ${formatTime(duration)}", color = Color.White, fontSize = 12.sp)
                }
            }
        }

        // 进度条拖动预览图：跟随滑块位置，抽不到帧时只显示时间
        if (scrubbing && controlsVisible && duration > 0f) {
            val previewFrac = (scrubPreviewTime / duration).coerceIn(0f, 1f)
            val previewWidth = 168.dp
            val previewOffsetX = ((maxWidth - previewWidth - 16.dp) * previewFrac).coerceIn(8.dp, maxWidth - previewWidth - 8.dp)
            Column(
                Modifier.align(Alignment.BottomStart).offset(x = previewOffsetX, y = (-118).dp)
                    .width(previewWidth)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val bitmap = scrubPreviewBitmap
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(videoAspect.coerceIn(0.5f, 2.4f)).clip(RoundedCornerShape(7.dp))
                    )
                } else {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(videoAspect.coerceIn(0.5f, 2.4f))
                            .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(7.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("预览", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                    }
                }
                Text(formatTime(scrubPreviewTime), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
}
