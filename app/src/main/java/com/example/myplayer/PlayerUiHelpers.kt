package com.example.myplayer

import android.app.Activity
import android.content.ContextWrapper
import android.os.Build
import android.util.Log
import android.view.SurfaceHolder
import android.view.WindowManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.net.Uri
import android.provider.MediaStore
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
import androidx.compose.ui.res.stringResource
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

@Composable
fun PlayerInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = PlayerMuted, fontSize = 11.sp, modifier = Modifier.weight(0.34f))
        Text(value, color = AppTheme.colors.text, fontSize = 11.sp, modifier = Modifier.weight(0.66f))
    }
}

fun formatBitrate(bitsPerSecond: Long): String {
    return if (bitsPerSecond >= 1_000_000L) String.format(java.util.Locale.US, "%.2f Mbps", bitsPerSecond / 1_000_000.0)
    else String.format(java.util.Locale.US, "%.0f kbps", bitsPerSecond / 1_000.0)
}

fun formatFileSize(bytes: Long, unknownLabel: String): String {
    if (bytes < 0L) return unknownLabel
    val mb = bytes / 1024.0 / 1024.0
    return if (mb >= 1024.0) String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0) else String.format(java.util.Locale.US, "%.1f MB", mb)
}

// › 展开后顶上一排用的图标+文字项（跟参考图那排一样：图标在上、文字在下，状态再下一行）
@Composable
fun TopRowItem(icon: String, label: String, state: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = .45f))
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
    // 每个按钮自带深色半透明圆底，浅色画面下也看得清（48dp 触摸范围不变）
    Box(
        Modifier.size(48.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = .45f))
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
    return if (hours > 0) "%02d:%02d:%02d".format(java.util.Locale.US, hours, minutes, secs)
    else "%02d:%02d".format(java.util.Locale.US, minutes, secs)
}

// 高级画面用的选项 chips：一行放不下自动换行，当前选中的用主题色
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdvChipRow(options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (label, value) ->
            TextButton(onClick = { onPick(value) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(label, color = if (current == value) PlayerAccent else AppTheme.colors.text, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

// 开关行：✓/□ + 文字，点击切换
@Composable
fun AdvToggleRow(checked: Boolean, label: String, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 6.dp)) {
        Text(if (checked) "✓ $label" else "□ $label", color = AppTheme.colors.text)
    }
}

// 细线滑块：2dp 细轨道 + 14dp 小圆点滑块，整体 28dp 高（默认 Slider 约 48dp，又粗又占地方）；
// 画面与字幕弹窗里的滑块都用它，声音弹窗和主进度条不动
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThinSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.height(28.dp),
        valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished,
        thumb = {
            Box(Modifier.size(14.dp).background(PlayerAccent, CircleShape))
        },
        track = { sliderState ->
            val fraction = if (sliderState.valueRange.endInclusive > sliderState.valueRange.start) {
                ((sliderState.value - sliderState.valueRange.start) / (sliderState.valueRange.endInclusive - sliderState.valueRange.start)).coerceIn(0f, 1f)
            } else 0f
            Box(Modifier.fillMaxWidth().height(2.dp)) {
                Box(Modifier.fillMaxWidth().height(2.dp).background(AppTheme.colors.trackInactive, RoundedCornerShape(1.dp)))
                Box(Modifier.fillMaxWidth(fraction).height(2.dp).background(PlayerAccent, RoundedCornerShape(1.dp)))
            }
        }
    )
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
    onDismiss: () -> Unit,
    confirmText: String? = null,
    content: @Composable () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        // 横竖屏按 Activity 窗口真实宽高判断。两个坑都不能踩：
        // 1) LocalConfiguration：语言包装（createConfigurationContext 拷贝）后
        //    可能停在启动时的方向，横屏仍走竖屏分支；
        // 2) Dialog 内的 BoxWithConstraints：Dialog 窗口高度是 wrap-content，
        //    maxHeight 不是屏幕高（随内容/无界），maxWidth > maxHeight 恒为假，
        //    5ce1136 就栽在这里，面板仍居中、限高 520dp、底部落到屏幕外。
        val context = LocalContext.current
        val density = LocalDensity.current.density
        val activity = remember(context) {
            var c: android.content.Context? = context
            while (c is ContextWrapper && c !is Activity) c = c.baseContext
            c as? Activity
        }
        // 每次重组都读当前窗口尺寸（不 remember）：打开面板时方向已定，
        // 旋转后下一次重组也能跟上。API 30+ 用 currentWindowMetrics，
        // 以下用 Activity decorView 的实际布局尺寸。
        // #342 仍判竖屏：activity.windowManager 绑的是 attachBaseContext 的
        // 语言包装 context，currentWindowMetrics 可能按冻结的竖屏配置算。
        // decorView 是物理布局尺寸，不受配置拷贝影响，优先用它。
        val decorW = activity?.window?.decorView?.width ?: 0
        val decorH = activity?.window?.decorView?.height ?: 0
        val metricsBounds = if (activity != null && Build.VERSION.SDK_INT >= 30)
            activity.windowManager.currentWindowMetrics.bounds else null
        val windowWidthDp: Float
        val windowHeightDp: Float
        if (decorW > 0 && decorH > 0) {
            windowWidthDp = decorW / density
            windowHeightDp = decorH / density
        } else if (metricsBounds != null) {
            windowWidthDp = metricsBounds.width() / density
            windowHeightDp = metricsBounds.height() / density
        } else {
            val dm = context.resources.displayMetrics
            windowWidthDp = dm.widthPixels / density
            windowHeightDp = dm.heightPixels / density
        }
        val isLandscape = windowWidthDp > windowHeightDp
        // 诊断一行（修好后删）：分清 activity 是否解包成功、各尺寸源谁在撒谎
        Log.i("MyPlayerPanel", "activity=${activity != null} decor=${decorW}x$decorH " +
            "metrics=${metricsBounds?.width()}x${metricsBounds?.height()} " +
            "dm=${context.resources.displayMetrics.widthPixels}x${context.resources.displayMetrics.heightPixels} " +
            "win=${windowWidthDp}x$windowHeightDp landscape=$isLandscape")
        // 内容限高同时受窗口高度约束：标题+间隔+按钮+内边距约 160dp，
        // 预留出来保证“完成”按钮始终在屏内、内容能滑到底。
        val contentMaxHeight = (windowHeightDp.dp - 160.dp)
            .coerceIn(80.dp, if (isLandscape) 200.dp else 520.dp)
        Box(Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier
                    .align(if (isLandscape) Alignment.CenterEnd else Alignment.Center)
                    .padding(start = if (isLandscape) 0.dp else 24.dp, end = if (isLandscape) 16.dp else 24.dp)
                    .fillMaxWidth(if (isLandscape) 0.44f else 1f)
                    .widthIn(max = 360.dp)
                    .heightIn(max = (windowHeightDp.dp - 32.dp).coerceAtLeast(120.dp)),
                shape = RoundedCornerShape(24.dp),
                color = AppTheme.colors.panel,
                border = androidx.compose.foundation.BorderStroke(1.dp, AppTheme.colors.border),
                shadowElevation = 6.dp
            ) {
                Column(Modifier.padding(24.dp)) {
                    Text(title, color = AppTheme.colors.text, fontSize = 22.sp)
                    Spacer(Modifier.height(16.dp))
                    Column(Modifier.heightIn(max = contentMaxHeight).verticalScroll(rememberScrollState())) {
                        content()
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) { Text(confirmText ?: stringResource(R.string.player_done), color = PlayerAccent) }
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

// 从 MainActivity.kt 移过来（腾空间，逻辑不变）：扫库 + 播放记录读写
fun scanMediaLibrary(context: android.content.Context): List<LibraryMedia> {
    // 哨兵值不本地化：MainActivity 的 DEVICE_MEDIA_FOLDER 比较和已存隐藏记录都用这个中文值，
    // 显示时在 UI 层映射为 player_device_media。
    val deviceMediaLabel = "设备媒体"
    val result = mutableListOf<LibraryMedia>()
    val collection = MediaStore.Files.getContentUri("external")
    val projection = arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.Video.VideoColumns.DURATION, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.SIZE, MediaStore.Video.VideoColumns.WIDTH, MediaStore.Video.VideoColumns.HEIGHT, MediaStore.MediaColumns.VOLUME_NAME)
    val selection = MediaStore.Files.FileColumns.MEDIA_TYPE + "=? OR " + MediaStore.Files.FileColumns.MEDIA_TYPE + "=?"
    val args = arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(), MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString())
    runCatching {
        context.contentResolver.query(collection, projection, selection, args, MediaStore.MediaColumns.DATE_MODIFIED + " DESC")?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val pathCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            val durationCol = cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
            val modifiedCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
            val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val widthCol = cursor.getColumnIndex(MediaStore.Video.VideoColumns.WIDTH)
            val heightCol = cursor.getColumnIndex(MediaStore.Video.VideoColumns.HEIGHT)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: context.getString(R.string.player_unnamed_media)
                val mime = cursor.getString(mimeCol) ?: ""
                val relativeFolder = if (pathCol >= 0) cursor.getString(pathCol)?.trimEnd('/') ?: deviceMediaLabel else deviceMediaLabel
                // 区分存储卷：内置保持相对路径（兼容已存的排除名单），内存卡用绝对路径
                val volumeCol = cursor.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
                val volume = if (volumeCol >= 0) cursor.getString(volumeCol) else null
                val folder = if (volume.isNullOrBlank() || volume == "external_primary" || relativeFolder == deviceMediaLabel) relativeFolder
                    else "/storage/$volume/$relativeFolder"
                val duration = if (durationCol >= 0) cursor.getLong(durationCol) else 0L
                val modified = if (modifiedCol >= 0) cursor.getLong(modifiedCol) else 0L
                val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                val width = if (widthCol >= 0) cursor.getInt(widthCol) else 0
                val height = if (heightCol >= 0) cursor.getInt(heightCol) else 0
                val mediaTypeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val mediaType = cursor.getInt(mediaTypeCol)
                // uri 必须带文件所在的存储卷：内存卡文件若拼成 external_primary，
                // 改名/删除时系统会当成跨卷移动直接拒绝（Changing volume ... not allowed）
                val uriVolume = volume?.takeIf { it.isNotBlank() } ?: "external_primary"
                val mediaCollection = when (mediaType) {
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ->
                        if (android.os.Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.getContentUri(uriVolume)
                        else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO ->
                        if (android.os.Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(uriVolume)
                        else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    else -> null
                }
                if (mediaCollection != null) {
                    val uri = android.content.ContentUris.withAppendedId(mediaCollection, id).toString()
                    result.add(LibraryMedia(uri, name, folder, mime, duration, modified, size, width, height))
                }
            }
        }
    }
    return result
}

data class PlaybackHistoryItem(
    val uri: String,
    val name: String,
    val position: Float,
    val duration: Float = 0f,
    val updated: Long = 0L
)

fun readPlaybackHistory(raw: String?): List<PlaybackHistoryItem> = runCatching {
    val array = org.json.JSONArray(raw ?: "[]")
    (0 until array.length()).mapNotNull { i ->
        array.optJSONObject(i)?.let { obj ->
            PlaybackHistoryItem(
                uri = obj.optString("uri"),
                name = obj.optString("name"),
                position = obj.optDouble("position", 0.0).toFloat(),
                duration = obj.optDouble("duration", 0.0).toFloat(),
                updated = obj.optLong("updated", 0L)
            )
        }
    }.filter { it.uri.isNotBlank() }
}.getOrDefault(emptyList())

fun writePlaybackHistory(items: List<PlaybackHistoryItem>): String = org.json.JSONArray().apply {
    items.forEach { item ->
        put(org.json.JSONObject()
            .put("uri", item.uri)
            .put("name", item.name)
            .put("position", item.position.toDouble())
            .put("duration", item.duration.toDouble())
            .put("updated", item.updated))
    }
}.toString()
