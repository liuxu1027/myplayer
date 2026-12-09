package com.example.myplayer

import android.view.SurfaceHolder
import android.view.WindowManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.net.Uri
import android.provider.OpenableColumns
import android.view.SurfaceView
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.documentfile.provider.DocumentFile
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.myplayer.player.MpvPlayer
import com.example.myplayer.player.MediaTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val PlayerAccent = Color(0xFF83DCCB)
val PlayerMuted = Color(0xFF9AA8B5)
@Composable
fun PlayerInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = PlayerMuted, fontSize = 11.sp, modifier = Modifier.weight(0.34f))
        Text(value, color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(0.66f))
    }
}

fun formatBitrate(bitsPerSecond: Long): String {
    return if (bitsPerSecond >= 1_000_000L) String.format(java.util.Locale.US, "%.2f Mbps", bitsPerSecond / 1_000_000.0)
    else String.format(java.util.Locale.US, "%.0f kbps", bitsPerSecond / 1_000.0)
}

fun formatFileSize(bytes: Long): String {
    if (bytes < 0L) return "未知"
    val mb = bytes / 1024.0 / 1024.0
    return if (mb >= 1024.0) String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0) else String.format(java.util.Locale.US, "%.1f MB", mb)
}

// › 展开后顶上一排用的图标+文字项（跟参考图那排一样：图标在上、文字在下，状态再下一行）
@Composable
fun TopRowItem(icon: String, label: String, state: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = .08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(icon, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(label, color = Color.White, fontSize = 11.sp, maxLines = 1)
        if (state.isNotBlank()) Text(state, color = PlayerAccent, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
fun FloatingPlayerButton(icon: String, description: String, onClick: () -> Unit) {
    // 直接显示图标，不带半透明圆底（48dp 触摸范围不变）
    Box(
        Modifier.size(48.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(icon, color = Color.White, fontSize = if (icon.length > 2) 12.sp else if (icon.length == 2 && icon[0].code > 0x4E00) 14.sp else 23.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun PlayerTool(label: String, onClick: () -> Unit) {
    Text(label, color = Color.White.copy(alpha = .9f), fontSize = 12.sp,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp))
}

fun formatTime(seconds: Float): String {
    if (!seconds.isFinite() || seconds < 0f) return "00:00"
    val total = seconds.toInt()
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val secs = total % 60
    return if (hours > 0) "%02d:%02d:%02d".format(hours, minutes, secs)
    else "%02d:%02d".format(minutes, secs)
}

// 高级画面用的选项 chips：一行放不下自动换行，当前选中的用主题色
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdvChipRow(options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (label, value) ->
            TextButton(onClick = { onPick(value) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(label, color = if (current == value) PlayerAccent else Color.White, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

// 开关行：✓/□ + 文字，点击切换
@Composable
fun AdvToggleRow(checked: Boolean, label: String, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 10.dp)) {
        Text(if (checked) "✓ $label" else "□ $label", color = Color.White)
    }
}

// 截屏命名模板：%f=视频名（不含扩展名），%w=宽，%h=高，%t=时间戳；留空用默认 MyPlayer_时间戳
fun expandShotTemplate(template: String, baseName: String, w: Int, h: Int, stamp: String): String {
    if (template.isBlank()) return "MyPlayer_$stamp"
    return template
        .replace("%f", baseName)
        .replace("%w", w.toString())
        .replace("%h", h.toString())
        .replace("%t", stamp)
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        .ifBlank { "MyPlayer_$stamp" }
}

// 播放器弹出菜单（字幕/画面/声音/倍速）：AlertDialog 只能居中，横屏会盖住画面中间；
// 用 Dialog + Box 对齐：横屏放右侧（留出左边看视频），竖屏居中
@Composable
fun SideDialog(
    title: String,
    isLandscape: Boolean,
    onDismiss: () -> Unit,
    confirmText: String = "完成",
    content: @Composable () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier.fillMaxSize(),
            contentAlignment = if (isLandscape) Alignment.CenterEnd else Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .padding(start = if (isLandscape) 0.dp else 24.dp, end = if (isLandscape) 16.dp else 24.dp)
                    .fillMaxWidth(if (isLandscape) 0.44f else 1f)
                    .widthIn(max = 360.dp),
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF151D26),
                shadowElevation = 6.dp
            ) {
                Column(Modifier.padding(24.dp)) {
                    Text(title, color = Color.White, fontSize = 22.sp)
                    Spacer(Modifier.height(16.dp))
                    // 横屏内容限高 200dp：标题+按钮+内边距约 150dp，总高约 350dp，360dp 高的横屏能完整显示
                    Column(Modifier.heightIn(max = if (isLandscape) 200.dp else 520.dp).verticalScroll(rememberScrollState())) {
                        content()
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) { Text(confirmText, color = PlayerAccent) }
                    }
                }
            }
        }
    }
}

// 播放器内选字幕：已设文件夹里的字幕文件
data class SubtitleFile(val uri: Uri, val name: String, val folder: String)

val SUBTITLE_EXTS = setOf("srt", "ass", "ssa", "vtt", "sub", "smi")

// 列出所有已设字幕文件夹里的字幕文件（IO 线程调用；授权丢了的文件夹跳过）
fun listSubtitleFiles(context: android.content.Context, folderUris: List<String>): List<SubtitleFile> {
    val out = mutableListOf<SubtitleFile>()
    for (uriStr in folderUris) {
        val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
        val folderName = subtitleFolderLabel(treeUri)
        val dir = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull() ?: continue
        val files = runCatching { dir.listFiles() }.getOrNull() ?: continue
        for (f in files) {
            if (f.isFile != true) continue
            val name = f.name ?: continue
            if (name.substringAfterLast('.', "").lowercase() in SUBTITLE_EXTS) out += SubtitleFile(f.uri, name, folderName)
        }
    }
    return out
}

// 与视频同名的程度：0=完全同名，1=同名+语言后缀（如 电影.zh.srt），2=无关
fun subtitleMatchRank(fileName: String, videoBaseName: String): Int {
    val base = fileName.substringBeforeLast('.', fileName).lowercase()
    val video = videoBaseName.lowercase()
    return when {
        base == video -> 0
        base.startsWith("$video.") -> 1
        else -> 2
    }
}

fun sortSubtitleFiles(files: List<SubtitleFile>, videoBaseName: String): List<SubtitleFile> {
    fun chineseFirst(name: String): Int {
        val n = name.lowercase()
        return if (listOf("zh", "chs", "cht", "cn", "中文", "简", "繁").any { n.contains(it) }) 0 else 1
    }
    return files.sortedWith(compareBy(
        { subtitleMatchRank(it.name, videoBaseName) },
        { if (subtitleMatchRank(it.name, videoBaseName) == 1) chineseFirst(it.name) else 0 },
        { it.name.lowercase() }
    ))
}

// 同名自动加载：只取排第一的同名字幕（完全同名或带语言后缀）；没有同名的返回 null
fun findBestSubtitleMatch(files: List<SubtitleFile>, videoBaseName: String): SubtitleFile? {
    val first = sortSubtitleFiles(files, videoBaseName).firstOrNull() ?: return null
    return if (subtitleMatchRank(first.name, videoBaseName) < 2) first else null
}
