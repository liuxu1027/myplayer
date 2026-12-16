package com.example.myplayer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myplayer.player.MediaTrack

/** Built-in and external subtitle source selection controls. */
@Composable
internal fun PlayerSubtitleTrackSourceContent(
    tracks: List<MediaTrack>,
    externalSubtitleName: String,
    onAddExternal: () -> Unit,
    onAutoSelect: () -> Unit,
    onDisable: () -> Unit,
    onSelectTrack: (MediaTrack) -> Unit
) {
    Text("字幕来源", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth().clickable(onClick = onAddExternal).padding(vertical = 8.dp)) {
        Text("＋ 添加外部字幕文件", color = AppTheme.colors.text)
    }
    if (externalSubtitleName.isNotBlank()) {
        Text("已加载：$externalSubtitleName", color = PlayerMuted, fontSize = 11.sp)
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onAutoSelect).padding(vertical = 6.dp)) {
        Text("自动选择内置字幕", color = AppTheme.colors.text)
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onDisable).padding(vertical = 6.dp)) {
        Text("关闭字幕", color = AppTheme.colors.text)
    }
    tracks.forEach { track ->
        Row(Modifier.fillMaxWidth().clickable { onSelectTrack(track) }.padding(vertical = 6.dp)) {
            Text(
                (track.title.ifBlank { track.language.ifBlank { "字幕轨道 ${track.id}" } }) +
                    if (track.selected) " ✓" else "",
                color = if (track.selected) PlayerAccent else AppTheme.colors.text
            )
        }
    }
}
