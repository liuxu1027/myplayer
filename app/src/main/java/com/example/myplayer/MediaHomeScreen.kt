@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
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
internal fun HomeScreen(
    modifier: Modifier = Modifier,
    onOpenUrl: () -> Unit,
    onOpenLocal: () -> Unit,
    onOpenCategory: (String) -> Unit = {},
    onPlayHistory: (String, Long) -> Unit = { _, _ -> },
    onOpenSetting: (String) -> Unit = {},
    library: List<LibraryMedia> = emptyList(),
    privateUris: Set<String> = emptySet(),
    privateNames: Set<String> = emptySet(),
    onOpenPrivateSpace: () -> Unit = {},
    onResetPrivatePin: () -> Unit = {},
    onHideMedia: (List<String>) -> Unit = {},
    requestDelete: (List<String>) -> Unit = {},
    requestRename: (LibraryMedia, String) -> Unit = { _, _ -> }
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val recentPrefs = remember { context.getSharedPreferences(PreferenceFiles.RECENT_PLAYBACK, android.content.Context.MODE_PRIVATE) }
    // 列表设置：是否在首页显示最近播放记录（继续播放卡片 + 播放记录入口）
    val listPrefs = remember { context.getSharedPreferences(PreferenceFiles.LIST_SETTINGS, android.content.Context.MODE_PRIVATE) }
    val showLocalHistory = listPrefs.getBoolean(PreferenceKeys.SHOW_LOCAL_HISTORY, true)
    var recentUri by remember { mutableStateOf(recentPrefs.getString(PreferenceKeys.URI, null)) }
    var recentName by remember { mutableStateOf(recentPrefs.getString(PreferenceKeys.NAME, "最近播放")) }
    var recentPosition by remember { mutableFloatStateOf(recentPrefs.getFloat(PreferenceKeys.POSITION, 0f)) }
    var history by remember { mutableStateOf(readPlaybackHistory(recentPrefs.getString(PreferenceKeys.ITEMS, "[]"))) }
    LaunchedEffect(Unit) {
        recentUri = recentPrefs.getString(PreferenceKeys.URI, null)
        recentName = recentPrefs.getString(PreferenceKeys.NAME, "最近播放")
        recentPosition = recentPrefs.getFloat(PreferenceKeys.POSITION, 0f)
    }
    // 媒体库扫描/删除完成后同步刷新首页的最近播放状态。
    LaunchedEffect(library) {
        recentUri = recentPrefs.getString(PreferenceKeys.URI, null)
        recentName = recentPrefs.getString(PreferenceKeys.NAME, "最近播放")
        recentPosition = recentPrefs.getFloat(PreferenceKeys.POSITION, 0f)
        history = readPlaybackHistory(recentPrefs.getString(PreferenceKeys.ITEMS, "[]"))
    }
    val spacePrefs = remember { context.getSharedPreferences(PreferenceFiles.MEDIA_SPACES, android.content.Context.MODE_PRIVATE) }
    var customSpaces by remember { mutableStateOf(spacePrefs.getStringSet(PreferenceKeys.CUSTOM, emptySet())?.toList() ?: emptyList()) }
    var addSpace by remember { mutableStateOf(false) }
    var deleteSpace by remember { mutableStateOf<String?>(null) }
    var spaceName by remember { mutableStateOf("") }
    // 继续播放：优先用单条最近记录（每 5 秒更新）；没有时用记录里的最新一条
    // 隐藏空间的影片不出现在首页：最近播放是私密影片时，顺延到最新一条非私密记录
    val lastPlayed: PlaybackHistoryItem? = if (recentUri != null && recentUri !in privateUris && (recentName ?: "") !in privateNames) {
        val previous = history.firstOrNull { it.uri == recentUri }
        val recentDuration = recentPrefs.getFloat(PreferenceKeys.DURATION, 0f).takeIf { it > 0f } ?: previous?.duration ?: 0f
        PlaybackHistoryItem(recentUri!!, recentName ?: "最近播放", recentPosition,
            recentDuration, previous?.updated ?: 0L)
    } else history.firstOrNull { it.uri !in privateUris && it.name !in privateNames }
    var showHistory by remember { mutableStateOf(false) }
    var showHiddenMenu by remember { mutableStateOf(false) }
    var pinMode by remember { mutableStateOf<String?>(null) }
    var showPinResetConfirm by remember { mutableStateOf(false) }
    // Round-2：分类长按菜单（重命名/删除）、海报封面轮换、单个媒体的长按操作
    var spaceAction by remember { mutableStateOf<String?>(null) }
    var renameSpace by remember { mutableStateOf<String?>(null) }
    var renameSpaceName by remember { mutableStateOf("") }
    var actionTarget by remember { mutableStateOf<LibraryMedia?>(null) }
    val movieItems = remember(library) { library.filter { classifyMedia(it) == "电影" } }
    val tvItems = remember(library) { library.filter { classifyMedia(it) == "电视剧" } }
    var posterTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(movieItems, tvItems) {
        while (true) {
            delay(5000)
            posterTick++
        }
    }
    val movieThumbUri = remember(movieItems, posterTick) { movieItems.randomOrNull()?.uri }
    val tvThumbUri = remember(tvItems, posterTick) { tvItems.randomOrNull()?.uri }
    Column(
        modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("MyPlayer", color = AppTheme.colors.text, fontSize = 29.sp, fontWeight = FontWeight.Bold)
                Text("让每一部影片，都有自己的空间", color = Muted, fontSize = 12.sp)
            }
            Image(
                painter = painterResource(id = R.drawable.ic_launcher_vector),
                contentDescription = "MyPlayer",
                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(15.dp))
                    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { showHiddenMenu = true }) }
            )
        }

        Spacer(Modifier.height(26.dp))
        if (showLocalHistory) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("继续播放", color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("播放记录  ›", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { history = readPlaybackHistory(recentPrefs.getString(PreferenceKeys.ITEMS, "[]")); showHistory = true }.padding(6.dp))
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(
                    if (AppTheme.isLight) Brush.linearGradient(listOf(AppTheme.colors.panel, AppTheme.colors.panelSoft))
                    else Brush.linearGradient(listOf(Color(0xFF263C48), Color(0xFF18232D), Panel))
                )
                .border(1.dp, AppTheme.colors.border, RoundedCornerShape(22.dp))
                .combinedClickable(
                    onClick = {
                        if (lastPlayed != null) onPlayHistory(lastPlayed.uri, (lastPlayed.position * 1000).toLong())
                        else {
                            // 没有播放记录也不跳文件管理器：随机播一部（优先视频）
                            val pool = library.filter { it.mime.startsWith("video/") }.ifEmpty { library }
                            val pick = pool.randomOrNull()
                            if (pick != null) onPlayHistory(pick.uri, 0L) else onOpenLocal()
                        }
                    },
                    onLongClick = { lastPlayed?.let { lp -> library.firstOrNull { it.uri == lp.uri }?.let { actionTarget = it } } }
                ).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (lastPlayed != null) VideoThumbnail(lastPlayed.uri, true, Modifier.width(104.dp).height(126.dp).clip(RoundedCornerShape(14.dp))) else PosterArt("RECENT", Modifier.width(104.dp).height(126.dp), 0)
            Spacer(Modifier.width(15.dp))
            Column(Modifier.weight(1f)) {
                Text(lastPlayed?.name ?: "媒体库尚未建立", color = AppTheme.colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(5.dp))
                Text(if (lastPlayed != null) "上次播放至 ${formatMediaDuration((lastPlayed.position * 1000).toLong())}，点击继续播放。" else "还没有播放记录，点击随机播放一部。", color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(14.dp))
                val lastDurationMs = ((lastPlayed?.duration ?: 0f) * 1000).toLong().takeIf { it > 0L }
                    ?: library.firstOrNull { it.uri == lastPlayed?.uri }?.duration
                    ?: (recentPrefs.getFloat(PreferenceKeys.DURATION, 0f) * 1000).toLong()
                val progress = if (lastPlayed != null && lastDurationMs > 0L) ((lastPlayed.position * 1000).toLong() / lastDurationMs.toFloat()).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(8.dp)).background(AppTheme.colors.text.copy(alpha = .14f))) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(Accent))
                }
                Spacer(Modifier.height(12.dp))
                Text(if (lastPlayed != null) "继续播放  →" else "随机播放  →", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

            Spacer(Modifier.height(26.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("媒体空间", color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("探索你的影片", color = Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PosterItem("电影", "电影", 0, movieItems.size, movieThumbUri) { onOpenCategory("电影") }
            PosterItem("电视剧", "电视剧", 1, tvItems.size, tvThumbUri) { onOpenCategory("电视剧") }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("自定义分类", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("＋ 添加分类", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { addSpace = true }.padding(6.dp))
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf("全部媒体", "待整理") + customSpaces).forEach { name ->
                Surface(
                    modifier = Modifier.combinedClickable(
                        onClick = { if (name == "全部媒体") onOpenCategory("全部") else onOpenCategory(name) },
                        onLongClick = { if (name != "全部媒体" && name != "待整理") spaceAction = name }
                    ),
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Transparent,
                    border = androidx.compose.foundation.BorderStroke(1.dp, Muted.copy(alpha = 0.5f))
                ) {
                    Text(name, color = AppTheme.colors.text, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }

        Spacer(Modifier.height(25.dp))
        Text("专业播放", color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp)
        ) {
            val proItems = listOf(
                Triple("◈", "硬件 / 软件解码", "解码方式"),
                Triple("▤", "字幕设置", "字幕设置"),
                Triple("◷", "播放速度", "播放速度"),
                Triple("⌘", "mpv.conf 高级参数", "高级设置"),
                Triple("?", "帮助文档", "帮助文档")
            )
            proItems.forEachIndexed { index, item ->
                Row(Modifier.fillMaxWidth().clickable { onOpenSetting(item.third) }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.first, color = Accent, fontSize = 17.sp, modifier = Modifier.width(34.dp))
                    Text(item.second, color = AppTheme.colors.textSecondary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("›", color = Muted, fontSize = 22.sp)
                }
                if (index != proItems.lastIndex) HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
            }
        }
    }
    if (showHistory) {
        AlertDialog(onDismissRequest = { showHistory = false }, title = { Text("播放记录") },
            text = { Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (history.isEmpty()) Text("还没有播放记录", color = Muted)
                history.filter { it.uri !in privateUris && it.name !in privateNames }.forEach { item -> Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).combinedClickable(
                        onClick = { showHistory = false; onPlayHistory(item.uri, (item.position * 1000).toLong()) },
                        onLongClick = { library.firstOrNull { it.uri == item.uri }?.let { actionTarget = it } }
                    )) { Text(item.name, color = AppTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("播放至 ${formatMediaDuration((item.position * 1000).toLong())}", color = Muted, fontSize = 11.sp) }
                    Text("×", color = Color(0xFFFF8888), fontSize = 22.sp, modifier = Modifier.clickable { history = history.filterNot { it.uri == item.uri }; recentPrefs.edit().putString(PreferenceKeys.ITEMS, writePlaybackHistory(history)).apply(); if (recentUri == item.uri) { recentPrefs.edit().remove(PreferenceKeys.URI).remove(PreferenceKeys.NAME).remove(PreferenceKeys.POSITION).remove(PreferenceKeys.DURATION).apply(); recentUri = null; recentName = null; recentPosition = 0f } }.padding(10.dp))
                }; HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f)) }
            } }, confirmButton = { TextButton(onClick = { history = emptyList(); recentPrefs.edit().putString(PreferenceKeys.ITEMS, "[]").remove(PreferenceKeys.URI).remove(PreferenceKeys.NAME).remove(PreferenceKeys.POSITION).remove(PreferenceKeys.DURATION).apply(); recentUri = null; recentName = null; recentPosition = 0f }) { Text("清空记录") } }, dismissButton = { TextButton(onClick = { showHistory = false }) { Text("关闭") } }, containerColor = Panel)
    }
    deleteSpace?.let { name ->
        AlertDialog(
            onDismissRequest = { deleteSpace = null },
            title = { Text("删除分类") },
            text = { Text("删除「${name}」分类？已加入该分类的媒体将恢复为待整理。") },
            confirmButton = { TextButton(onClick = {
                customSpaces = customSpaces - name
                spacePrefs.edit().putStringSet(PreferenceKeys.CUSTOM, customSpaces.toSet()).apply()
                removeMediaCategory(context, name)
                deleteSpace = null
            }) { Text("删除", color = Color(0xFFFF7777)) } },
            dismissButton = { TextButton(onClick = { deleteSpace = null }) { Text("取消") } },
            containerColor = Panel
        )
    }
    // 自定义分类长按操作：使用 Material 3 原生底部弹出面板。
    spaceAction?.let { name ->
        ModalBottomSheet(
            onDismissRequest = { spaceAction = null },
            containerColor = Panel,
            contentColor = AppTheme.colors.text,
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp)
            ) {
                Text("分类操作", color = AppTheme.colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("「${name}」", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp, bottom = 10.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { renameSpace = name; renameSpaceName = name; spaceAction = null }
                        .padding(vertical = 16.dp, horizontal = 4.dp)
                ) { Text("重命名", color = AppTheme.colors.text, fontSize = 15.sp) }
                HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { deleteSpace = name; spaceAction = null }
                        .padding(vertical = 16.dp, horizontal = 4.dp)
                ) { Text("删除分类", color = Color(0xFFFF7777), fontSize = 15.sp) }
                Text(
                    "取消",
                    color = Accent,
                    modifier = Modifier.align(Alignment.End).clickable { spaceAction = null }.padding(12.dp)
                )
            }
        }
    }
    renameSpace?.let { oldName ->
        AlertDialog(
            onDismissRequest = { renameSpace = null },
            title = { Text("重命名分类") },
            text = { OutlinedTextField(value = renameSpaceName, onValueChange = { renameSpaceName = it }, label = { Text("分类名称") }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                val value = renameSpaceName.trim()
                if (value.isNotEmpty() && value != oldName && value !in customSpaces) {
                    customSpaces = customSpaces.map { if (it == oldName) value else it }
                    spacePrefs.edit().putStringSet(PreferenceKeys.CUSTOM, customSpaces.toSet()).apply()
                    renameMediaCategory(context, oldName, value)
                }
                renameSpace = null
            }) { Text("确定") } },
            dismissButton = { TextButton(onClick = { renameSpace = null }) { Text("取消") } },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }
    if (addSpace) {
        AlertDialog(
            onDismissRequest = { addSpace = false; spaceName = "" },
            title = { Text("添加媒体分类") },
            text = { OutlinedTextField(value = spaceName, onValueChange = { spaceName = it }, label = { Text("分类名称") }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                val value = spaceName.trim()
                if (value.isNotEmpty() && value !in customSpaces) {
                    customSpaces = customSpaces + value
                    spacePrefs.edit().putStringSet(PreferenceKeys.CUSTOM, customSpaces.toSet()).apply()
                }
                addSpace = false; spaceName = ""
            }) { Text("添加") } },
            dismissButton = { TextButton(onClick = { addSpace = false }) { Text("取消") } },
            containerColor = Panel
        )
    }
    // Round-2：首页媒体项长按操作（改名 / 删除 / 移入分类）
    actionTarget?.let { item ->
        MediaItemActionsDialog(
            item = item,
            categories = customSpaces,
            onRename = { requestRename(item, it) },
            onDelete = { requestDelete(listOf(item.uri)) },
            onMoveToCategory = { updateMediaCategory(context, item.uri, it, true) },
            onHide = { onHideMedia(listOf(item.uri)) },
            onDismiss = { actionTarget = null }
        )
    }
    // 隐藏菜单：双击首页右上角图标打开，入口只有隐藏空间
    if (showHiddenMenu) {
        AlertDialog(
            onDismissRequest = { showHiddenMenu = false },
            title = { Text("隐藏菜单") },
            text = {
                Column {
                    Row(Modifier.fillMaxWidth().clickable { showHiddenMenu = false; pinMode = if (readPinHash(context) == null) "setup" else "verify" }.padding(vertical = 12.dp)) { Text("隐藏空间", color = AppTheme.colors.text) }
                    Text("双击首页右上角图标打开", color = Muted, fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showHiddenMenu = false }) { Text("关闭") } },
            containerColor = Panel
        )
    }
    // 私密空间 PIN：首次进设 PIN，之后每次进都要输；忘记 PIN 可重置（清 PIN + 全部移出隐藏空间）
    pinMode?.let { mode ->
        PrivatePinDialog(
            mode = mode,
            onSuccess = { pinMode = null; onOpenPrivateSpace() },
            onDismiss = { pinMode = null },
            onForgotPin = if (mode == "verify") { { showPinResetConfirm = true } } else null
        )
    }
    if (showPinResetConfirm) {
        AlertDialog(
            onDismissRequest = { showPinResetConfirm = false },
            title = { Text("重置 PIN") },
            text = { Text("重置会清除 PIN，并把隐藏空间里的文件全部移回正常列表（文件本身还在）。确定吗？") },
            confirmButton = { TextButton(onClick = { showPinResetConfirm = false; pinMode = null; onResetPrivatePin() }) { Text("重置", color = Color(0xFFFF7777)) } },
            dismissButton = { TextButton(onClick = { showPinResetConfirm = false }) { Text("取消") } },
            containerColor = Panel
        )
    }
}




/**
 * Shared item renderer used by both the File page and direct Category pages.
 * Selection, thumbnail-click behavior and visual layouts stay consistent.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun androidx.compose.foundation.lazy.LazyListScope.mediaItemRows(
    mediaItems: List<LibraryMedia>,
    layoutMode: String,
    selectedUris: Set<String>,
    thumbnailSelect: Boolean,
    newLabelDays: Int,
    onItemClick: (LibraryMedia) -> Unit,
    onItemLongClick: (LibraryMedia) -> Unit,
    onThumbnailClick: (LibraryMedia) -> Unit
) {
    when (layoutMode) {
        LAYOUT_GRID -> items(mediaItems.chunked(3), key = { row -> row.joinToString("|") { it.uri } }) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { item ->
                    MediaGridCard(
                        modifier = Modifier.weight(1f),
                        item = item,
                        selected = item.uri in selectedUris,
                        newLabelDays = newLabelDays,
                        onClick = { onItemClick(item) },
                        onLongClick = { onItemLongClick(item) },
                        onThumbnailClick = { onThumbnailClick(item) }
                    )
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(8.dp))
        }
        LAYOUT_THUMBNAIL -> items(mediaItems, key = { it.uri }) { item ->
            MediaThumbnailRow(
                item = item,
                selected = item.uri in selectedUris,
                newLabelDays = newLabelDays,
                onClick = { onItemClick(item) },
                onLongClick = { onItemLongClick(item) },
                onThumbnailClick = { onThumbnailClick(item) }
            )
        }
        else -> items(mediaItems, key = { it.uri }) { item ->
            MediaListRow(
                item = item,
                selected = item.uri in selectedUris,
                newLabelDays = newLabelDays,
                onClick = { onItemClick(item) },
                onLongClick = { onItemLongClick(item) },
                onThumbnailClick = { onThumbnailClick(item) }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaGridCard(
    modifier: Modifier = Modifier,
    item: LibraryMedia,
    selected: Boolean,
    newLabelDays: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onThumbnailClick: () -> Unit
) {
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Accent.copy(alpha = .25f) else Panel)
            .border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(8.dp)
    ) {
        VideoThumbnail(
            uri = item.uri,
            isVideo = item.mime.startsWith("video/"),
            modifier = Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(8.dp))
                .combinedClickable(onClick = onThumbnailClick, onLongClick = onLongClick)
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.name, color = AppTheme.colors.text, fontSize = 11.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (isNewMedia(item, newLabelDays)) { Spacer(Modifier.width(4.dp)); NewBadge() }
        }
        Text(formatMediaDuration(item.duration), color = Muted, fontSize = 10.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaThumbnailRow(
    item: LibraryMedia,
    selected: Boolean,
    newLabelDays: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onThumbnailClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (selected) Accent.copy(alpha = .25f) else Panel)
            .border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        VideoThumbnail(
            uri = item.uri,
            isVideo = item.mime.startsWith("video/"),
            modifier = Modifier.size(96.dp, 54.dp).clip(RoundedCornerShape(8.dp))
                .combinedClickable(onClick = onThumbnailClick, onLongClick = onLongClick)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.name, color = AppTheme.colors.text, fontSize = 13.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (isNewMedia(item, newLabelDays)) { Spacer(Modifier.width(4.dp)); NewBadge() }
            }
            Text(if (item.mime.startsWith("video/")) "视频 · ${formatMediaDuration(item.duration)}" else "音频",
                color = Muted, fontSize = 10.sp)
        }
    }
    HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaListRow(
    item: LibraryMedia,
    selected: Boolean,
    newLabelDays: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onThumbnailClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (selected) Accent.copy(alpha = .25f) else Panel)
            .border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.width(34.dp).combinedClickable(onClick = onThumbnailClick, onLongClick = onLongClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (item.mime.startsWith("audio/")) Icons.Outlined.MusicNote else Icons.Outlined.PlayCircle,
                contentDescription = item.name, tint = Accent, modifier = Modifier.size(22.dp)
            )
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.name, color = AppTheme.colors.text, fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (isNewMedia(item, newLabelDays)) { Spacer(Modifier.width(4.dp)); NewBadge() }
            }
            Text(if (item.mime.startsWith("audio/")) "音频" else "视频", color = Muted, fontSize = 10.sp)
        }
        Text(formatMediaDuration(item.duration), color = Muted, fontSize = 10.sp)
    }
    HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
}

@Composable
internal fun ViewOptionTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = if (selected) Accent else AppTheme.colors.text, modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = if (selected) Accent else AppTheme.colors.text, fontSize = 12.sp, fontWeight = FontWeight.Light, maxLines = 1)
    }
}

@Composable
internal fun ViewOptionsDialog(
    contentMode: String,
    layoutMode: String,
    sortMode: String,
    sortAscending: Boolean,
    includeContentMode: Boolean = true,
    onContentMode: (String) -> Unit,
    onLayoutMode: (String) -> Unit,
    onSortMode: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val contentOptions = listOf(
        CONTENT_FILES to Icons.Outlined.Description,
        CONTENT_FOLDERS to Icons.Outlined.Folder
    )
    val layoutOptions = listOf(LAYOUT_LIST to Icons.Outlined.ViewList, LAYOUT_GRID to Icons.Outlined.GridView, LAYOUT_THUMBNAIL to Icons.Outlined.Image)
    val sortOptions = listOf(
        SORT_TITLE to Icons.Outlined.SortByAlpha,
        SORT_DATE to Icons.Outlined.CalendarMonth,
        SORT_LENGTH to Icons.Outlined.Timer
    )
    val sortDirectionLabel = when (sortMode) {
        SORT_TITLE -> if (sortAscending) "A>Z" else "Z>A"
        SORT_DATE -> if (sortAscending) "旧" else "新"
        SORT_LENGTH -> if (sortAscending) "短" else "长"
        else -> ""
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成", color = Accent, fontWeight = FontWeight.Light) } },
        containerColor = Panel,
        titleContentColor = AppTheme.colors.text,
        textContentColor = AppTheme.colors.text,
        title = { Text("视图", fontWeight = FontWeight.Light) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (includeContentMode) Column(Modifier.weight(2f)) {
                        Text("视图模式", color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.Light)
                        Row(Modifier.fillMaxWidth()) {
                            contentOptions.forEach { (label, icon) ->
                                ViewOptionTile(label, icon, contentMode == label, Modifier.weight(1f)) { onContentMode(label) }
                            }
                        }
                    }
                    Column(Modifier.weight(if (includeContentMode) 3f else 1f)) {
                        Text("布局", color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.Light)
                        Row(Modifier.fillMaxWidth()) {
                            layoutOptions.forEach { (label, icon) ->
                                ViewOptionTile(label, icon, layoutMode == label, Modifier.weight(1f)) { onLayoutMode(label) }
                            }
                        }
                    }
                }
                HorizontalDivider(color = AppTheme.colors.border, modifier = Modifier.padding(vertical = 8.dp))
                Text("排序", color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.Light)
                sortOptions.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { (label, icon) ->
                            val displayLabel = if (sortMode == label) "$label $sortDirectionLabel" else label
                            ViewOptionTile(displayLabel, icon, sortMode == label, Modifier.weight(1f)) { onSortMode(label) }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    )
}
