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
internal fun FileSection(
    modifier: Modifier = Modifier, media: List<LibraryMedia>, status: String,
    onScan: () -> Unit, onPick: () -> Unit, onPlay: (String) -> Unit, initialFilter: String = "全部",
    requestDelete: (List<String>) -> Unit = {}, requestRename: (LibraryMedia, String) -> Unit = { _, _ -> },
    hiddenFolders: Set<String> = emptySet(), onExcludeFolder: (String) -> Unit = {},
    onHideMedia: (List<String>) -> Unit = {}
) {
    var filter by remember(initialFilter) { mutableStateOf(initialFilter) }
    val context = LocalContext.current
    var searchText by remember { mutableStateOf("") }
    val categoryPrefs = remember { context.getSharedPreferences(PreferenceFiles.MEDIA_SPACES, android.content.Context.MODE_PRIVATE) }
    val customCategories = remember { categoryPrefs.getStringSet(PreferenceKeys.CUSTOM, emptySet())?.toList() ?: emptyList() }
    val assignmentPrefs = remember { context.getSharedPreferences(PreferenceFiles.MEDIA_SPACE_ASSIGNMENTS, android.content.Context.MODE_PRIVATE) }
    var assignmentVersion by remember { mutableIntStateOf(0) }
    val excludedPrefs = remember { context.getSharedPreferences(PreferenceFiles.MEDIA_LIBRARY, android.content.Context.MODE_PRIVATE) }
    val listSettings = remember { ListSettingsRepository(context) }
    // 列表设置：通过统一仓库读取缩略图选择与 NEW 标签天数。
    val thumbnailSelect = listSettings.thumbnailSelect()
    val newLabelDays = listSettings.newLabelDays()
    var folderAction by remember { mutableStateOf<String?>(null) }
    var contentMode by remember { mutableStateOf(listSettings.contentMode()) }
    var layoutMode by remember { mutableStateOf(listSettings.layoutMode()) }
    var sortMode by remember { mutableStateOf(listSettings.sortMode()) }
    var sortAscending by remember { mutableStateOf(listSettings.sortAscending(sortMode)) }
    var showViewOptions by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<LibraryMedia?>(null) }
    // Round-2：删除与改名已提升到 MyPlayerApp（requestDelete / requestRename 参数）；文件夹默认收起并持久化
    var expandedFolders by remember { mutableStateOf(listSettings.expandedFolders()) }
    LaunchedEffect(expandedFolders) {
        listSettings.setExpandedFolders(expandedFolders)
    }
    BackHandler(enabled = selectedUris.isNotEmpty()) { selectedUris = emptySet() }
    val grouped = remember(media, filter, hiddenFolders, searchText, assignmentVersion, contentMode, sortMode, sortAscending) {
        val filtered = media.asSequence()
            .filter { item -> item.folder !in hiddenFolders }
            .filter { item -> searchText.isBlank() || item.name.contains(searchText.trim(), ignoreCase = true) }
            .filter { item ->
                if (filter in customCategories) filter in (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet()) else if (filter == "待整理") (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet()).isEmpty() else when (filter) {
                    "视频" -> item.mime.startsWith("video/")
                    "音频" -> item.mime.startsWith("audio/")
                    "电影" -> classifyMedia(item) == "电影"
                    "电视剧" -> classifyMedia(item) == "电视剧"
                    else -> true
                }
            }
            .toList()
        if (contentMode == CONTENT_FILES) {
            mapOf("" to sortMediaItems(filtered, sortMode, sortAscending))
        } else {
            filtered.groupBy { it.folder }
                .mapValues { (_, items) -> sortMediaItems(items, sortMode, sortAscending) }
                .toSortedMap()
        }
    }
    val visibleCount = remember(grouped, contentMode) { if (contentMode == CONTENT_FOLDERS) grouped.size else grouped.values.sumOf { it.size } }
    // Round-2：记住列表位置（滚动索引+偏移持久化，返回时恢复；索引按当前总行数夹紧）
    val totalRows = if (contentMode == CONTENT_FOLDERS) grouped.size else grouped.size + visibleCount
    val listState = rememberLazyListState()
    // 位置恢复：列表有内容后再跳一次（只一次）；创建时媒体可能还没加载完
    var scrollRestored by remember { mutableStateOf(false) }
    LaunchedEffect(totalRows, expandedFolders) {
        if (!scrollRestored && totalRows > 0) {
            // 列表设置“向下滚动到上次播放的媒体”：先找到它所在的文件夹并展开，再跳到它那一行
            val scrollToLast = listSettings.scrollToLastPlayed()
            val lastUri = context.getSharedPreferences(PreferenceFiles.RECENT_PLAYBACK, android.content.Context.MODE_PRIVATE).getString(PreferenceKeys.URI, null)
            if (scrollToLast && lastUri != null) {
                var rowIndex = -1
                var targetFolder: String? = null
                var row = 0
                for ((folder, folderItems) in grouped) {
                    val pos = folderItems.indexOfFirst { it.uri == lastUri }
                    if (pos >= 0) {
                        targetFolder = folder
                        if (folder in expandedFolders) rowIndex = row + 1 + pos
                        break
                    }
                    row += 1 + if (folder in expandedFolders) folderItems.size else 0
                }
                if (targetFolder != null) {
                    if (targetFolder !in expandedFolders) {
                        expandedFolders = expandedFolders + targetFolder
                        return@LaunchedEffect
                    }
                    if (rowIndex >= 0) {
                        listState.scrollToItem(rowIndex.coerceIn(0, maxOf(0, totalRows - 1)))
                        scrollRestored = true
                        return@LaunchedEffect
                    }
                }
            }
            val idx = listSettings.fileScrollIndex().coerceIn(0, maxOf(0, totalRows - 1))
            val off = listSettings.fileScrollOffset()
            if (idx > 0 || off > 0) listState.scrollToItem(idx, off)
            scrollRestored = true
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            listSettings.setFileScrollPosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
    }
    Column(modifier.fillMaxSize().background(Bg).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("媒体文件", color = AppTheme.colors.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text(status, color = Muted, fontSize = 11.sp)
            }
            Text("视图", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { showViewOptions = true }.padding(10.dp))
            Text("扫描", color = Accent, modifier = Modifier.clickable { onScan() }.padding(10.dp))
            Text("＋", color = Accent, fontSize = 23.sp, modifier = Modifier.clickable { onPick() }.padding(8.dp))
        }
        OutlinedTextField(value = searchText, onValueChange = { searchText = it }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true, placeholder = { Text("搜索媒体名称") }, leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = "搜索", tint = Muted) })
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            (listOf("全部", "视频", "音频", "电影", "电视剧", "待整理") + customCategories).forEach { value ->
                FilterChip(selected = filter == value, onClick = { filter = value }, label = { Text(value) })
            }
        }
        if (visibleCount == 0) {
            Column(
                Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(if (media.isEmpty()) "尚未发现媒体文件" else "此分类没有媒体文件", color = AppTheme.colors.text, fontSize = 18.sp)
                Text("允许访问媒体后会自动扫描设备中的视频和音频。", color = Muted, fontSize = 12.sp)
                Button(onClick = onScan) { Text("重新扫描") }
                TextButton(onClick = onPick) { Text("从文件管理器添加") }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                grouped.forEach { (folder, folderItems) ->
                    if (contentMode != CONTENT_FILES) item(key = "folder:$folder") {
                        Row(
                            Modifier.fillMaxWidth().combinedClickable(onClick = { expandedFolders = if (folder in expandedFolders) expandedFolders - folder else expandedFolders + folder }, onLongClick = { folderAction = folder }).padding(top = 14.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (folder in expandedFolders) Icons.Outlined.FolderOpen else Icons.Outlined.Folder,
                                    contentDescription = folder,
                                    tint = Accent,
                                    modifier = Modifier.size(25.dp)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(folder, color = AppTheme.colors.text, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${folderItems.size} 项", color = Muted, fontSize = 11.sp)
                        }
                    }
                    if (contentMode == CONTENT_FILES || folder in expandedFolders) {
                        val toggleSelect = { item: LibraryMedia ->
                            selectedUris = if (item.uri in selectedUris) selectedUris - item.uri else selectedUris + item.uri
                        }
                        val itemClick = { item: LibraryMedia ->
                            if (selectedUris.isNotEmpty()) toggleSelect(item) else onPlay(item.uri)
                        }
                        val itemLongClick = { item: LibraryMedia -> selectedUris = selectedUris + item.uri }
                        // 列表设置“选择缩略图”：点缩略图/图标进多选，否则跟整行一样（播放）
                        val thumbClick = { item: LibraryMedia ->
                            if (thumbnailSelect) toggleSelect(item) else itemClick(item)
                        }
                        mediaItemRows(folderItems, layoutMode, selectedUris, thumbnailSelect, newLabelDays, itemClick, itemLongClick, thumbClick)
                    }
                }
            }
        }
        // 固定在列表下方的操作栏：选择项目时不插入列表顶部，不改变项目原有位置。
        if (selectedUris.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            SelectionBar(
                count = selectedUris.size,
                onRename = { renameTarget = media.firstOrNull { it.uri == selectedUris.first() } },
                onMove = { showMoveDialog = true },
                onHide = { onHideMedia(selectedUris.toList()); selectedUris = emptySet() },
                onDelete = { requestDelete(selectedUris.toList()); selectedUris = emptySet() },
                onClear = { selectedUris = emptySet() }
            )
        }
    }
    folderAction?.let { folder -> AlertDialog(onDismissRequest = { folderAction = null }, title = { Text("文件夹操作") }, text = { Text(folder) }, confirmButton = { TextButton(onClick = { val uris = media.filter { it.folder == folder }.map { it.uri }; folderAction = null; requestDelete(uris) }) { Text("删除文件夹内容", color = Color(0xFFFF7777)) } }, dismissButton = { Row { TextButton(onClick = { onExcludeFolder(folder); folderAction = null }) { Text("排除此文件夹") }; TextButton(onClick = { folderAction = null }) { Text("取消") } } }, containerColor = Panel, titleContentColor = AppTheme.colors.text, textContentColor = Muted) }
    if (showMoveDialog) {
        MoveToCategoryDialog(
            categories = customCategories,
            onPick = { category ->
                selectedUris.forEach { uri -> updateMediaCategory(context, uri, category, true) }
                assignmentVersion++
                selectedUris = emptySet()
                showMoveDialog = false
            },
            onDismiss = { showMoveDialog = false }
        )
    }
    renameTarget?.let { item ->
        RenameDialog(
            currentName = item.name,
            onConfirm = { name -> requestRename(item, name); selectedUris = emptySet(); renameTarget = null },
            onDismiss = { renameTarget = null }
        )
    }
    if (showViewOptions) {
        ViewOptionsDialog(
            contentMode = contentMode,
            layoutMode = layoutMode,
            sortMode = sortMode,
            sortAscending = sortAscending,
            onContentMode = { value -> contentMode = value; listSettings.setContentMode(value) },
            onLayoutMode = { value -> layoutMode = value; listSettings.setLayoutMode(value) },
            onSortMode = { value ->
                if (value == sortMode) sortAscending = !sortAscending
                else { sortMode = value; sortAscending = defaultSortAscending(value) }
                listSettings.setSort(sortMode, sortAscending)
            },
            onDismiss = { showViewOptions = false }
        )
    }

}

// Round-2：分类直达页，直接展示该分类内容，不经过文件页
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CategoryScreen(
    modifier: Modifier = Modifier, media: List<LibraryMedia>, filter: String,
    onPlay: (String) -> Unit, onScan: () -> Unit,
    requestDelete: (List<String>) -> Unit = {}, requestRename: (LibraryMedia, String) -> Unit = { _, _ -> },
    onHideMedia: (List<String>) -> Unit = {}
) {
    val context = LocalContext.current
    val categoryPrefs = remember { context.getSharedPreferences(PreferenceFiles.MEDIA_SPACES, android.content.Context.MODE_PRIVATE) }
    val customCategories = remember { categoryPrefs.getStringSet(PreferenceKeys.CUSTOM, emptySet())?.toList() ?: emptyList() }
    val assignmentPrefs = remember { context.getSharedPreferences(PreferenceFiles.MEDIA_SPACE_ASSIGNMENTS, android.content.Context.MODE_PRIVATE) }
    var assignmentVersion by remember { mutableIntStateOf(0) }
    val libraryPrefs = remember { context.getSharedPreferences(PreferenceFiles.MEDIA_LIBRARY, android.content.Context.MODE_PRIVATE) }
    val listSettings = remember { ListSettingsRepository(context) }
    // 文件页与分类页共享同一套列表外观设置。
    val thumbnailSelect = listSettings.thumbnailSelect()
    val newLabelDays = listSettings.newLabelDays()
    var layoutMode by remember { mutableStateOf(listSettings.layoutMode()) }
    var sortMode by remember { mutableStateOf(listSettings.sortMode()) }
    var sortAscending by remember { mutableStateOf(listSettings.sortAscending(sortMode)) }
    var showViewOptions by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<LibraryMedia?>(null) }
    BackHandler(enabled = selectedUris.isNotEmpty()) { selectedUris = emptySet() }
    val items = remember(media, filter, assignmentVersion, sortMode, sortAscending) {
        sortMediaItems(media.filter { item ->
            if (filter in customCategories) filter in (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet())
            else if (filter == "待整理") (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet()).isEmpty()
            else when (filter) {
                "视频" -> item.mime.startsWith("video/")
                "音频" -> item.mime.startsWith("audio/")
                "电影" -> classifyMedia(item) == "电影"
                "电视剧" -> classifyMedia(item) == "电视剧"
                else -> true
            }
        }, sortMode, sortAscending)
    }
    // 分类页也记位置（按分类分开存；网格模式一行 3 个，行数要折算）
    val catListState = rememberLazyListState()
    var catRestoredFor by remember { mutableStateOf<String?>(null) }
    val catRows = if (layoutMode == LAYOUT_GRID) (items.size + 2) / 3 else items.size
    LaunchedEffect(catRows, filter) {
        if (catRestoredFor != filter && catRows > 0) {
            val idx = libraryPrefs.getInt(PreferenceKeys.categoryScrollIndex(filter), 0).coerceIn(0, maxOf(0, catRows - 1))
            val off = libraryPrefs.getInt(PreferenceKeys.categoryScrollOffset(filter), 0)
            if (idx > 0 || off > 0) catListState.scrollToItem(idx, off)
            catRestoredFor = filter
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            libraryPrefs.edit()
                .putInt(PreferenceKeys.categoryScrollIndex(filter), catListState.firstVisibleItemIndex)
                .putInt(PreferenceKeys.categoryScrollOffset(filter), catListState.firstVisibleItemScrollOffset)
                .apply()
        }
    }
    Box(modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (filter == "全部") "全部媒体" else filter, color = AppTheme.colors.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text("共 ${items.size} 个媒体", color = Muted, fontSize = 11.sp)
            }
            Text("视图", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { showViewOptions = true }.padding(10.dp))
        }
        if (items.isEmpty()) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("此分类没有媒体文件", color = AppTheme.colors.text, fontSize = 18.sp)
                Text("长按文件页里的媒体可移入分类。", color = Muted, fontSize = 12.sp)
                Button(onClick = onScan) { Text("重新扫描") }
            }
        } else {
            val toggleSelect = { item: LibraryMedia ->
                selectedUris = if (item.uri in selectedUris) selectedUris - item.uri else selectedUris + item.uri
            }
            val itemClick = { item: LibraryMedia ->
                if (selectedUris.isNotEmpty()) toggleSelect(item) else onPlay(item.uri)
            }
            val itemLongClick = { item: LibraryMedia -> selectedUris = selectedUris + item.uri }
            // 列表设置“选择缩略图”：点缩略图/图标进多选，否则跟整行一样（播放）
            val thumbClick = { item: LibraryMedia ->
                if (thumbnailSelect) toggleSelect(item) else itemClick(item)
            }
            LazyColumn(state = catListState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = if (selectedUris.isNotEmpty()) 104.dp else 20.dp)) {
                mediaItemRows(items, layoutMode, selectedUris, thumbnailSelect, newLabelDays, itemClick, itemLongClick, thumbClick)
            }
        }
        }
        if (selectedUris.isNotEmpty()) {
            SelectionBar(
                modifier = Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
                count = selectedUris.size,
                onRename = { renameTarget = items.firstOrNull { it.uri == selectedUris.first() } },
                onMove = { showMoveDialog = true },
                onHide = { onHideMedia(selectedUris.toList()); selectedUris = emptySet() },
                onDelete = { requestDelete(selectedUris.toList()); selectedUris = emptySet() },
                onClear = { selectedUris = emptySet() }
            )
        }
    }
    if (showMoveDialog) {
        MoveToCategoryDialog(
            categories = customCategories,
            onPick = { category ->
                selectedUris.forEach { uri -> updateMediaCategory(context, uri, category, true) }
                assignmentVersion++
                selectedUris = emptySet()
                showMoveDialog = false
            },
            onDismiss = { showMoveDialog = false }
        )
    }
    renameTarget?.let { item ->
        RenameDialog(
            currentName = item.name,
            onConfirm = { name -> requestRename(item, name); selectedUris = emptySet(); renameTarget = null },
            onDismiss = { renameTarget = null }
        )
    }
    if (showViewOptions) {
        ViewOptionsDialog(
            contentMode = CONTENT_FILES,
            layoutMode = layoutMode,
            sortMode = sortMode,
            sortAscending = sortAscending,
            includeContentMode = false,
            onContentMode = {},
            onLayoutMode = { value -> layoutMode = value; listSettings.setLayoutMode(value) },
            onSortMode = { value ->
                if (value == sortMode) sortAscending = !sortAscending
                else { sortMode = value; sortAscending = defaultSortAscending(value) }
                listSettings.setSort(sortMode, sortAscending)
            },
            onDismiss = { showViewOptions = false }
        )
    }
}

internal fun updateMediaCategory(context: android.content.Context, uri: String, category: String, enabled: Boolean) {
    val prefs = context.getSharedPreferences(PreferenceFiles.MEDIA_SPACE_ASSIGNMENTS, android.content.Context.MODE_PRIVATE)
    val categories = (prefs.getStringSet(uri, emptySet()) ?: emptySet()).toMutableSet()
    if (enabled) categories.add(category) else categories.remove(category)
    prefs.edit().putStringSet(uri, categories).apply()
}

internal fun removeMediaCategory(context: android.content.Context, category: String) {
    val prefs = context.getSharedPreferences(PreferenceFiles.MEDIA_SPACE_ASSIGNMENTS, android.content.Context.MODE_PRIVATE)
    val editor = prefs.edit()
    prefs.all.forEach { (key, value) ->
        val assigned = (value as? Set<*>)?.filterIsInstance<String>()?.toMutableSet() ?: return@forEach
        if (assigned.remove(category)) editor.putStringSet(key, assigned)
    }
    editor.apply()
}

// Round-2：分类改名时同步所有媒体的归属集合
internal fun renameMediaCategory(context: android.content.Context, oldName: String, newName: String) {
    val prefs = context.getSharedPreferences(PreferenceFiles.MEDIA_SPACE_ASSIGNMENTS, android.content.Context.MODE_PRIVATE)
    val editor = prefs.edit()
    prefs.all.forEach { (key, value) ->
        val assigned = (value as? Set<*>)?.filterIsInstance<String>()?.toMutableSet() ?: return@forEach
        if (assigned.remove(oldName)) {
            assigned.add(newName)
            editor.putStringSet(key, assigned)
        }
    }
    editor.apply()
}

// Round-2：文件改名后同步播放记录里的显示名（直接改 raw JSON，保留 updated 字段）
internal fun updatePlaybackName(context: android.content.Context, uri: String, newName: String) {
    val prefs = context.getSharedPreferences(PreferenceFiles.RECENT_PLAYBACK, android.content.Context.MODE_PRIVATE)
    val editor = prefs.edit()
    if (prefs.getString(PreferenceKeys.URI, null) == uri) editor.putString(PreferenceKeys.NAME, newName)
    val array = runCatching { org.json.JSONArray(prefs.getString(PreferenceKeys.ITEMS, "[]") ?: "[]") }.getOrDefault(org.json.JSONArray())
    var changed = false
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        if (obj.optString("uri") == uri) {
            obj.put("name", newName)
            changed = true
        }
    }
    if (changed) editor.putString(PreferenceKeys.ITEMS, array.toString())
    editor.apply()
}

// 隐藏空间页：只显示 privateUris 里的媒体；点播、长按多选可移出或删除
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PrivateSpaceScreen(
    modifier: Modifier = Modifier, media: List<LibraryMedia>,
    onPlay: (String) -> Unit,
    onUnhide: (List<String>) -> Unit,
    requestDelete: (List<String>) -> Unit = {}
) {
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showChangePin by remember { mutableStateOf(false) }
    BackHandler(enabled = selectedUris.isNotEmpty()) { selectedUris = emptySet() }
    Column(modifier.fillMaxSize().background(Bg).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("隐藏空间", color = AppTheme.colors.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text("共 ${media.size} 个媒体 · 不会出现在首页、文件和分类里", color = Muted, fontSize = 11.sp)
            }
            Text("修改 PIN", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { showChangePin = true }.padding(8.dp))
        }
        if (showChangePin) {
            PrivatePinDialog(mode = "change", onSuccess = { showChangePin = false }, onDismiss = { showChangePin = false })
        }
        if (selectedUris.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("已选 ${selectedUris.size} 项", color = AppTheme.colors.text, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
                Text("移出隐藏空间", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onUnhide(selectedUris.toList()); selectedUris = emptySet() }.padding(8.dp))
                Text("删除", color = Color(0xFFFF7777), fontSize = 13.sp, modifier = Modifier.clickable { requestDelete(selectedUris.toList()); selectedUris = emptySet() }.padding(8.dp))
                Text("✕", color = Muted, fontSize = 16.sp, modifier = Modifier.clickable { selectedUris = emptySet() }.padding(8.dp))
            }
        }
        if (media.isEmpty()) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("隐藏空间是空的", color = AppTheme.colors.text, fontSize = 18.sp)
                Text("长按文件页或分类页里的媒体，选“隐藏”即可移入这里。", color = Muted, fontSize = 12.sp)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp)) {
                items(media, key = { it.uri }) { item ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (item.uri in selectedUris) Accent.copy(alpha = .25f) else Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
                            .combinedClickable(
                                onClick = { if (selectedUris.isNotEmpty()) selectedUris = if (item.uri in selectedUris) selectedUris - item.uri else selectedUris + item.uri else onPlay(item.uri) },
                                onLongClick = { selectedUris = selectedUris + item.uri }
                            )
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        VideoThumbnail(uri = item.uri, isVideo = item.mime.startsWith("video/"), modifier = Modifier.width(72.dp).height(54.dp).clip(RoundedCornerShape(8.dp)))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, color = AppTheme.colors.text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(formatMediaDuration(item.duration), color = Muted, fontSize = 11.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun MoveToCategoryDialog(categories: List<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移入分类") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (categories.isEmpty()) Text("还没有自定义分类，先在首页添加一个。", color = Muted)
                categories.forEach { category ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(category) }.padding(vertical = 12.dp)) {
                        Text(category, color = AppTheme.colors.text)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = Panel,
        titleContentColor = AppTheme.colors.text,
        textContentColor = Muted
    )
}

@Composable
private fun RenameDialog(currentName: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名") },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("新名称") }, singleLine = true)
        },
        confirmButton = { TextButton(onClick = { onConfirm(name.trim()) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = Panel,
        titleContentColor = AppTheme.colors.text,
        textContentColor = Muted
    )
}

// Round-2：单个媒体的长按操作（首页继续播放卡片与播放记录用）：改名 / 删除 / 移入分类
@Composable
internal fun MediaItemActionsDialog(
    item: LibraryMedia,
    categories: List<String>,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onMoveToCategory: (String) -> Unit,
    onHide: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var showRename by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    if (showRename) {
        RenameDialog(currentName = item.name, onConfirm = { onRename(it); showRename = false; onDismiss() }, onDismiss = { showRename = false })
    } else if (showMove) {
        MoveToCategoryDialog(categories = categories, onPick = { onMoveToCategory(it); showMove = false; onDismiss() }, onDismiss = { showMove = false })
    } else {
        // 媒体长按操作使用真正的 Material 3 ModalBottomSheet，从屏幕底部弹出。
        ModalBottomSheet(
            onDismissRequest = onDismiss,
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
                Text("媒体操作", color = AppTheme.colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(item.name, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp, bottom = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { showRename = true }
                        .padding(vertical = 16.dp, horizontal = 4.dp)
                ) { Text("改名", color = AppTheme.colors.text, fontSize = 15.sp) }
                HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { onDelete(); onDismiss() }
                        .padding(vertical = 16.dp, horizontal = 4.dp)
                ) { Text("删除文件", color = Color(0xFFFF7777), fontSize = 15.sp) }
                HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { showMove = true }
                        .padding(vertical = 16.dp, horizontal = 4.dp)
                ) { Text("移入分类", color = AppTheme.colors.text, fontSize = 15.sp) }
                if (onHide != null) {
                    HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable { onHide(); onDismiss() }
                            .padding(vertical = 16.dp, horizontal = 4.dp)
                    ) { Text("移入隐藏空间", color = AppTheme.colors.text, fontSize = 15.sp) }
                }
                Text(
                    "取消",
                    color = Accent,
                    modifier = Modifier.align(Alignment.End).clickable { onDismiss() }.padding(12.dp)
                )
            }
        }
    }
}

// Round-2：多选操作栏（文件页与分类直达页共用）
@Composable
private fun SelectionBar(
    modifier: Modifier = Modifier,
    count: Int,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onHide: (() -> Unit)? = null,
    onDelete: () -> Unit,
    onClear: () -> Unit
) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("已选 $count 项", color = AppTheme.colors.text, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
        if (count == 1) Text("改名", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onRename() }.padding(8.dp))
        Text("移入分类", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onMove() }.padding(8.dp))
        if (onHide != null) Text("隐藏", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onHide() }.padding(8.dp))
        Text("删除", color = Color(0xFFFF7777), fontSize = 13.sp, modifier = Modifier.clickable { onDelete() }.padding(8.dp))
        Text("✕", color = Muted, fontSize = 16.sp, modifier = Modifier.clickable { onClear() }.padding(8.dp))
    }
}

