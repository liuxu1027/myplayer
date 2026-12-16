package com.example.myplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.example.myplayer.player.MediaTrack

@Composable
internal fun PlayerInfoPanel(
    displayName: String,
    mediaMime: String,
    videoCodec: String,
    videoWidth: Int,
    videoHeight: Int,
    videoAspect: Float,
    videoFps: Float,
    videoBitrate: Long,
    fileSize: Long,
    duration: Float,
    position: Float,
    tracks: List<MediaTrack>,
    decoderPreference: String,
    onDismiss: () -> Unit,
    readRecentLogs: () -> String
) {
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.CenterStart)
                .padding(start = 10.dp, top = 58.dp, bottom = 92.dp)
                .widthIn(max = 320.dp)
                .fillMaxWidth(0.78f)
                .clip(RoundedCornerShape(22.dp))
                .background(AppTheme.colors.panel.copy(alpha = 0.91f))
                .border(1.dp, AppTheme.colors.border, RoundedCornerShape(22.dp))
                .padding(horizontal = 11.dp, vertical = 9.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ⓘ  视频信息", color = AppTheme.colors.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("×", color = AppTheme.colors.text, fontSize = 26.sp, modifier = Modifier.clickable(onClick = onDismiss).padding(horizontal = 8.dp))
            }
            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .18f))
            Text(displayName, color = AppTheme.colors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
            PlayerInfoRow("媒体类型", mediaMime.ifBlank { "未知" })
            PlayerInfoRow("视频编码", videoCodec.ifBlank { "读取中 / 不可用" })
            PlayerInfoRow("视频分辨率", if (videoWidth > 0 && videoHeight > 0) "${videoWidth} × ${videoHeight}" else "读取中 / 不可用")
            PlayerInfoRow("画面比例", String.format(java.util.Locale.US, "%.2f:1", videoAspect))
            PlayerInfoRow("帧率", if (videoFps > 0f) String.format(java.util.Locale.US, "%.3f fps", videoFps) else "读取中 / 不可用")
            PlayerInfoRow("视频码率", if (videoBitrate > 0L) formatBitrate(videoBitrate) else "读取中 / 不可用")
            PlayerInfoRow("文件大小", if (fileSize >= 0L) formatFileSize(fileSize) else "未知")
            PlayerInfoRow("总时长", formatTime(duration))
            PlayerInfoRow("当前进度", "${formatTime(position)} / ${formatTime(duration)}")
            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .14f))
            Text("轨道信息", color = PlayerAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            val audioTracks = tracks.filter { it.type == "audio" }
            val subtitleTracks = tracks.filter { it.type == "sub" }
            PlayerInfoRow("音频轨道", if (audioTracks.isEmpty()) "无 / 读取中" else "${audioTracks.size} 条 · " + (audioTracks.firstOrNull { it.selected }?.let { it.title.ifBlank { it.language.ifBlank { "音轨 ${it.id}" } } } ?: "未选择"))
            PlayerInfoRow("字幕轨道", if (subtitleTracks.isEmpty()) "无 / 读取中" else "${subtitleTracks.size} 条 · " + (subtitleTracks.firstOrNull { it.selected }?.let { it.title.ifBlank { it.language.ifBlank { "字幕 ${it.id}" } } } ?: "未启用"))
            val decoderLabel = if (displayName.substringAfterLast('.', "").lowercase() in listOf("mkv", "webm")) "软件解码（容器兼容策略）" else when (decoderPreference) {
                "no" -> "软件解码"
                "auto" -> "自动硬件解码"
                "auto-safe" -> "安全自动解码"
                else -> decoderPreference
            }
            PlayerInfoRow("解码偏好", decoderLabel)
            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .14f))
            var debugLogs by remember { mutableStateOf("") }
            LaunchedEffect(Unit) {
                while (true) {
                    debugLogs = readRecentLogs()
                    delay(1000)
                }
            }
            val clipboard = LocalClipboardManager.current
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("调试日志", color = PlayerAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("复制", color = PlayerAccent, fontSize = 12.sp,
                    modifier = Modifier.clickable { clipboard.setText(AnnotatedString(debugLogs)) }.padding(6.dp))
            }
            Text(
                debugLogs.ifBlank { "暂无日志" },
                color = AppTheme.colors.text.copy(alpha = 0.85f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 13.sp
            )
        }
    }
}
