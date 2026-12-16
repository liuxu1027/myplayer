package com.example.myplayer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** External subtitle browser content; file loading and SAF launchers stay in PlayerScreen. */
@Composable
internal fun PlayerSubtitleFilePickerContent(
    folderUris: List<String>,
    files: List<SubtitleFile>?,
    onBack: () -> Unit,
    onSelect: (SubtitleFile) -> Unit,
    onAddFolder: () -> Unit,
    onSystemPicker: () -> Unit
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onBack).padding(vertical = 8.dp)) {
        Text("‹ 返回字幕设置", color = PlayerAccent)
    }
    if (folderUris.isEmpty()) {
        Text("还没有设置字幕文件夹", color = AppTheme.colors.text)
        Text("去设置 > 列表 > 字幕文件夹添加，之后这里会列出文件夹里的字幕。", color = PlayerMuted, fontSize = 12.sp, lineHeight = 17.sp)
    } else if (files == null) {
        Text("正在查找字幕…", color = PlayerMuted)
    } else if (files.isEmpty()) {
        Text("这些文件夹里没有找到字幕文件", color = AppTheme.colors.text)
        Text("只认 .srt/.ass/.ssa/.vtt/.sub/.smi，换个文件夹试试。", color = PlayerMuted, fontSize = 12.sp, lineHeight = 17.sp)
    } else {
        files.forEach { file ->
            Row(Modifier.fillMaxWidth().clickable { onSelect(file) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(file.name, color = AppTheme.colors.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(file.folder, color = PlayerMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
        }
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onAddFolder).padding(vertical = 8.dp)) {
        Text("＋ 添加文件夹", color = PlayerAccent)
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onSystemPicker).padding(vertical = 8.dp)) {
        Text("用系统选择器", color = AppTheme.colors.text)
    }
}
