@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.example.myplayer

import android.os.Bundle
import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.provider.MediaStore
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.media.MediaScannerConnection
import androidx.core.content.ContextCompat
import androidx.annotation.RequiresApi
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.ViewList
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SettingsSection(modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    Column(modifier.fillMaxSize().background(Bg).padding(20.dp)) {
        Text("播放设置", color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("播放器偏好与高级选项", color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(22.dp))
        listOf("列表" to "文件列表外观与扫描", "启动器图标" to "矢量图标 / 叶子图标", "主题" to "深色 / 浅色线条").forEach { item ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(14.dp))
                    .clickable { onSelect(item.first) }.padding(17.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(item.first, color = AppTheme.colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(item.second, color = Muted, fontSize = 11.sp)
                }
                Text("›", color = Accent, fontSize = 24.sp)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

// 列表设置里的开关行（标题 + 说明 + 右侧复选框，整行可点）
@Composable
private fun ListToggleRow(title: String, subtitle: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onToggle(!checked) }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = AppTheme.colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            Text(subtitle, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Spacer(Modifier.width(12.dp))
        Checkbox(checked = checked, onCheckedChange = onToggle, colors = CheckboxDefaults.colors(checkedColor = Accent, uncheckedColor = Muted))
    }
}

// 列表设置里的跳转行（标题 + 说明 + 右侧数值或 ›）
@Composable
private fun ListValueRow(title: String, subtitle: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = AppTheme.colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            Text(subtitle, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Spacer(Modifier.width(12.dp))
        if (value.isNotBlank()) Text(value, color = Accent, fontSize = 14.sp) else Text("›", color = Accent, fontSize = 24.sp)
    }
}

// 列表设置：外观与扫描；悬浮按钮/标记/扩展名/隐藏文件已去掉
@Composable
internal fun ListSettingsPage(modifier: Modifier = Modifier, onBack: () -> Unit, onOpenFolders: () -> Unit, onOpenSubtitleFolders: () -> Unit = {}, onRescan: () -> Unit = {}) {
    val context = LocalContext.current
    val listSettings = remember { ListSettingsRepository(context) }
    var subtitleFolderCount by remember { mutableStateOf(listSettings.subtitleFolderCount()) }
    var autoLoadSubtitle by remember { mutableStateOf(listSettings.subtitleAutoLoad()) }
    var scrollToLast by remember { mutableStateOf(listSettings.scrollToLastPlayed()) }
    var thumbnailSelect by remember { mutableStateOf(listSettings.thumbnailSelect()) }
    var showHistory by remember { mutableStateOf(listSettings.showLocalHistory()) }
    var newDays by remember { mutableIntStateOf(listSettings.newLabelDays()) }
    var respectNomedia by remember { mutableStateOf(listSettings.respectNoMedia()) }
    var showNewDialog by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().background(Bg).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = AppTheme.colors.text, fontSize = 24.sp, modifier = Modifier.clickable { onBack() }.padding(end = 16.dp))
            Text("列表", color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(22.dp))
        Text("外观", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        ListToggleRow("向下滚动到上次播放的媒体", "自动滚动到上次播放媒体的位置。", scrollToLast) { scrollToLast = it; listSettings.setScrollToLastPlayed(it) }
        ListToggleRow("选择缩略图", "触摸缩略图或图标切换到选择模式。", thumbnailSelect) { thumbnailSelect = it; listSettings.setThumbnailSelect(it) }
        ListToggleRow("Show local playback history", "Display recent local playback history on the home page.", showHistory) { showHistory = it; listSettings.setShowLocalHistory(it) }
        ListValueRow("\"NEW\"标签显示时长", "若文件在此时间段内被修改，则会显示\"NEW\"标签", if (newDays == 0) "关闭" else "${newDays}天") { showNewDialog = true }
        Spacer(Modifier.height(22.dp))
        Text("扫描", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        ListValueRow("文件夹", "选择媒体库中包括的文件夹", "") { onOpenFolders() }
        val allFilesGranted = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
        ListValueRow("所有文件访问", "私密空间隐藏时直接移动改名文件，需要此授权", if (allFilesGranted) "已授权" else "未授权") {
            runCatching {
                context.startActivity(
                    android.content.Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:${context.packageName}")
                    )
                )
            }
        }
        ListToggleRow("识别 .nomedia", "若文件夹或其上级文件夹中存在\".nomedia\"文件，则从视频列表排除此文件夹中任何媒体文件", respectNomedia) { respectNomedia = it; listSettings.setRespectNoMedia(it); onRescan() }
        Spacer(Modifier.height(22.dp))
        Text("字幕", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        ListValueRow("字幕文件夹", "播放器选字幕与自动加载同名字幕时查找的文件夹", if (subtitleFolderCount == 0) "未设置" else "${subtitleFolderCount}个") { onOpenSubtitleFolders() }
        ListToggleRow("同名字幕自动加载", "播放视频时自动加载与视频同名的字幕。", autoLoadSubtitle) { autoLoadSubtitle = it; listSettings.setSubtitleAutoLoad(it) }
    }
    if (showNewDialog) {
        AlertDialog(onDismissRequest = { showNewDialog = false }, title = { Text("\"NEW\"标签显示时长") },
            text = {
                Column {
                    listOf("关闭" to 0, "1天" to 1, "3天" to 3, "7天" to 7, "30天" to 30).forEach { (label, days) ->
                        Row(Modifier.fillMaxWidth().clickable { newDays = days; listSettings.setNewLabelDays(days); showNewDialog = false }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = newDays == days, onClick = { newDays = days; listSettings.setNewLabelDays(days); showNewDialog = false })
                            Spacer(Modifier.width(8.dp))
                            Text(label, color = AppTheme.colors.text)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showNewDialog = false }) { Text("完成") } },
            containerColor = Panel, titleContentColor = AppTheme.colors.text, textContentColor = Muted)
    }
}

// 文件夹显隐：勾选批量操作；隐藏切换显隐；移除从列表删掉（可重新添加）
@Composable
internal fun FolderPickerPage(
    modifier: Modifier = Modifier,
    folders: List<String>,
    hiddenFolders: Set<String>,
    onBack: () -> Unit,
    onToggleHidden: (Set<String>) -> Unit,
    onRemove: (Set<String>) -> Unit,
    onAdd: () -> Unit,
    onRefresh: () -> Unit
) {
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    Column(modifier.fillMaxSize().background(Bg).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = AppTheme.colors.text, fontSize = 24.sp, modifier = Modifier.clickable { onBack() }.padding(end = 16.dp))
            Text("文件夹", color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("⟳", color = Accent, fontSize = 22.sp, modifier = Modifier.clickable { onRefresh() }.padding(8.dp))
        }
        Spacer(Modifier.height(16.dp))
        if (folders.isEmpty()) {
            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("还没有文件夹", color = AppTheme.colors.text, fontSize = 18.sp)
                Text("先扫描媒体库，或点下面的添加。", color = Muted, fontSize = 12.sp)
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(folders, key = { it }) { folder ->
                    val hidden = folder in hiddenFolders
                    Row(
                        Modifier.fillMaxWidth().clickable { selected = if (folder in selected) selected - folder else selected + folder }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = folder in selected, onCheckedChange = { checked -> selected = if (checked) selected + folder else selected - folder }, colors = CheckboxDefaults.colors(checkedColor = Accent, uncheckedColor = Muted))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            folderDisplayPath(folder),
                            color = if (hidden) Muted else AppTheme.colors.text,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                            style = if (hidden) androidx.compose.ui.text.TextStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough) else androidx.compose.ui.text.TextStyle.Default
                        )
                    }
                    HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Text("添加", color = Accent, fontSize = 15.sp, modifier = Modifier.clickable { onAdd() }.padding(10.dp))
            Text("隐藏", color = if (selected.isEmpty()) Muted else Accent, fontSize = 15.sp, modifier = Modifier.clickable(enabled = selected.isNotEmpty()) { onToggleHidden(selected); selected = emptySet() }.padding(10.dp))
            Text("移除", color = if (selected.isEmpty()) Muted else Accent, fontSize = 15.sp, modifier = Modifier.clickable(enabled = selected.isNotEmpty()) { onRemove(selected); selected = emptySet() }.padding(10.dp))
        }
    }
}

// 字幕文件夹：添加后播放器内选字幕与同名自动加载都从这里找；每个文件夹只需授权一次
@Composable
internal fun SubtitleFoldersPage(modifier: Modifier = Modifier, onBack: () -> Unit) {
    val context = LocalContext.current
    var folders by remember { mutableStateOf(readSubtitleFolderUris(context)) }
    var message by remember { mutableStateOf("") }
    // 授权还在不在：丢了的标出来，重新添加即可
    val granted = remember { context.contentResolver.persistedUriPermissions.map { it.uri.toString() }.toSet() }
    val subtitleFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        treeUri?.let {
            val err = addSubtitleFolder(context, it)
            if (err == null) { folders = readSubtitleFolderUris(context); message = "" }
            else message = err
        }
    }
    Column(modifier.fillMaxSize().background(Bg).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = AppTheme.colors.text, fontSize = 24.sp, modifier = Modifier.clickable { onBack() }.padding(end = 16.dp))
            Text("字幕文件夹", color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        Text("播放器里选字幕、同名自动加载，都从这里找。每个文件夹只需授权一次。", color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
        if (message.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(message, color = Color(0xFFFF8A80), fontSize = 12.sp)
        }
        Spacer(Modifier.height(16.dp))
        if (folders.isEmpty()) {
            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("还没有字幕文件夹", color = AppTheme.colors.text, fontSize = 18.sp)
                Text("点下面的添加，选一次文件夹就行。", color = Muted, fontSize = 12.sp)
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(folders, key = { it }) { uriStr ->
                    val label = subtitleFolderLabel(android.net.Uri.parse(uriStr))
                    val ok = uriStr in granted
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(label, color = AppTheme.colors.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!ok) Text("授权已失效，重新添加即可", color = Color(0xFFFF8A80), fontSize = 11.sp)
                        }
                        Text("移除", color = Accent, fontSize = 14.sp, modifier = Modifier.clickable {
                            removeSubtitleFolders(context, setOf(uriStr))
                            folders = readSubtitleFolderUris(context)
                        }.padding(8.dp))
                    }
                    HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Text("添加", color = Accent, fontSize = 15.sp, modifier = Modifier.clickable { subtitleFolderPicker.launch(null) }.padding(10.dp))
        }
    }
}

// 列表设置 → 识别 .nomedia：文件夹本身或任一上级文件夹里有 .nomedia 文件即排除
internal fun folderHasNomedia(folder: String): Boolean {
    val root = android.os.Environment.getExternalStorageDirectory().path
    var path = folder.trimEnd('/')
    while (true) {
        val dir = if (path.startsWith("/storage/")) path else "$root/$path"
        if (java.io.File("$dir/.nomedia").exists()) return true
        if (path.isEmpty() || path == "/storage") return false
        path = path.substringBeforeLast('/', "")
    }
}

// 文件夹在列表里显示的绝对路径（媒体库文件夹是 MediaStore 的 RELATIVE_PATH）
private fun folderDisplayPath(folder: String): String {
    if (folder.startsWith("/storage/")) return folder
    val root = android.os.Environment.getExternalStorageDirectory().path
    return if (folder == "设备媒体" || folder.isBlank()) root else "$root/$folder"
}

// 字幕文件夹（设置 > 列表 > 字幕文件夹）：播放器内选字幕与同名自动加载都从这里找；
// 存的是 SAF 文件夹授权的 tree URI（PlayerScreen 也读同一份偏好），文件夹本身不挪地方

