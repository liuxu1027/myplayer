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
import androidx.compose.ui.res.stringResource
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

data class LibraryMedia(
    val uri: String,
    val name: String,
    val folder: String,
    val mime: String,
    val duration: Long,
    val modified: Long = 0L,
    val size: Long = 0L,
    val width: Int = 0,
    val height: Int = 0
)

// 隐藏空间改名隐藏的记录：文件改成 .myhide 后媒体库不再收录，靠这份记录在隐藏空间里显示原名并播放/移出
private const val HIDE_SUFFIX = ".myhide"

private fun readPrivateRecords(prefs: android.content.SharedPreferences): List<LibraryMedia> {
    val raw = prefs.getString("hidden_records", null) ?: return emptyList()
    return runCatching {
        val array = org.json.JSONArray(raw)
        List(array.length()) { index ->
            val obj = array.getJSONObject(index)
            LibraryMedia(
                uri = obj.getString("uri"),
                name = obj.getString("name"),
                folder = obj.optString("folder"),
                mime = obj.optString("mime"),
                duration = obj.optLong("duration"),
                modified = obj.optLong("modified"),
                size = obj.optLong("size"),
                width = obj.optInt("width"),
                height = obj.optInt("height")
            )
        }
    }.getOrDefault(emptyList())
}

private fun writePrivateRecords(prefs: android.content.SharedPreferences, records: List<LibraryMedia>) {
    val array = org.json.JSONArray()
    records.forEach { item ->
        array.put(org.json.JSONObject()
            .put("uri", item.uri).put("name", item.name).put("folder", item.folder)
            .put("mime", item.mime).put("duration", item.duration).put("modified", item.modified)
            .put("size", item.size).put("width", item.width).put("height", item.height))
    }
    prefs.edit().putString("hidden_records", array.toString()).apply()
}

// 内部键（英文）：只作状态/持久化比较，显示文案走 stringResource；旧中文持久化值由下面 migrate* 兼容
private const val TAB_HOME = "home"
private const val TAB_FILES = "files"
private const val TAB_NETWORK = "network"
private const val TAB_SETTINGS = "settings"
private const val TAB_CATEGORY = "category"
private const val TAB_PRIVATE = "private"
private const val SETTING_DECODER = "decoder"
private const val SETTING_SUBTITLES = "subtitles"
private const val SETTING_PLAYBACK_SPEED = "playback_speed"
private const val SETTING_DEFAULT_ORIENTATION = "default_orientation"
private const val SETTING_THEME = "theme"
private const val SETTING_LANGUAGE = "language"
private const val SETTING_ADVANCED = "advanced"
private const val SETTING_LAUNCHER_ICON = "launcher_icon"
private const val SETTING_LIST = "list"
private const val SETTING_HELP_DOC = "help_doc"
private const val FILTER_ALL = "all"
private const val FILTER_VIDEOS = "videos"
private const val FILTER_AUDIO = "audio"
private const val FILTER_MOVIES = "movies"
private const val FILTER_TV_SHOWS = "tv_shows"
private const val FILTER_UNCATEGORIZED = "uncategorized"
private const val FILTER_OTHER = "other"
private const val CONTENT_ALL_FOLDERS = "all_folders"
private const val CONTENT_FILES = "files"
private const val CONTENT_FOLDERS = "folders"
private const val LAYOUT_LIST = "list"
private const val LAYOUT_GRID = "grid"
private const val LAYOUT_THUMBNAIL = "thumbnail"
private const val SORT_TITLE = "title"
private const val SORT_DATE = "date"
private const val SORT_LENGTH = "length"
// “设备媒体”哨兵：由 PlayerUiHelpers.scanMediaLibrary 产生、且已存进隐藏记录的 folder，本文件内统一引用此常量；
// 改键需与产生方及存量记录一起改，不能只改这里
private const val DEVICE_MEDIA_FOLDER = "设备媒体"

// 持久化旧中文值兼容迁移（content_mode / view_mode / sort_mode）
private fun migrateContentMode(value: String?): String = when (value) {
    "文件", CONTENT_FILES -> CONTENT_FILES
    "文件夹", CONTENT_FOLDERS -> CONTENT_FOLDERS
    else -> CONTENT_FILES
}
private fun migrateLayoutMode(value: String?): String = when (value) {
    "网格", LAYOUT_GRID -> LAYOUT_GRID
    "缩略图", LAYOUT_THUMBNAIL -> LAYOUT_THUMBNAIL
    else -> LAYOUT_LIST
}
private fun migrateSortMode(value: String?): String = when (value) {
    "日期", SORT_DATE -> SORT_DATE
    "长度", SORT_LENGTH -> SORT_LENGTH
    else -> SORT_TITLE
}
// 分类页滚动位置旧键后缀（cat_scroll_index_电影 等），读不到新键时回退旧键
private fun legacyCategoryScrollKey(filter: String): String = when (filter) {
    FILTER_ALL -> "全部"
    FILTER_VIDEOS -> "视频"
    FILTER_AUDIO -> "音频"
    FILTER_MOVIES -> "电影"
    FILTER_TV_SHOWS -> "电视剧"
    FILTER_UNCATEGORIZED -> "待整理"
    else -> filter
}

@Composable
private fun mainTabLabel(tab: String): String = when (tab) {
    TAB_FILES -> stringResource(R.string.main_files)
    TAB_NETWORK -> stringResource(R.string.main_network)
    TAB_SETTINGS -> stringResource(R.string.main_settings)
    TAB_PRIVATE -> stringResource(R.string.main_private_space)
    else -> stringResource(R.string.main_home)
}

@Composable
private fun mainFilterLabel(filter: String): String = when (filter) {
    FILTER_ALL -> stringResource(R.string.main_all)
    FILTER_VIDEOS -> stringResource(R.string.main_videos)
    FILTER_AUDIO -> stringResource(R.string.main_audio)
    FILTER_MOVIES -> stringResource(R.string.main_movies)
    FILTER_TV_SHOWS -> stringResource(R.string.main_tv_shows)
    FILTER_UNCATEGORIZED -> stringResource(R.string.main_uncategorized)
    else -> filter
}

@Composable
private fun mainSettingTitle(setting: String): String = when (setting) {
    SETTING_DECODER -> stringResource(R.string.main_decoder)
    SETTING_SUBTITLES -> stringResource(R.string.main_subtitle_settings)
    SETTING_PLAYBACK_SPEED -> stringResource(R.string.main_playback_speed)
    SETTING_DEFAULT_ORIENTATION -> stringResource(R.string.main_default_orientation)
    SETTING_THEME -> stringResource(R.string.main_theme)
    SETTING_LANGUAGE -> stringResource(R.string.main_language)
    else -> stringResource(R.string.main_auto_aspect_ratio)
}

@Composable
private fun mainViewOptionLabel(key: String): String = when (key) {
    CONTENT_FILES -> stringResource(R.string.main_files)
    CONTENT_FOLDERS -> stringResource(R.string.main_folders)
    LAYOUT_GRID -> stringResource(R.string.main_grid)
    LAYOUT_THUMBNAIL -> stringResource(R.string.main_thumbnail)
    SORT_DATE -> stringResource(R.string.main_sort_date)
    SORT_LENGTH -> stringResource(R.string.main_sort_length)
    SORT_TITLE -> stringResource(R.string.main_sort_title)
    else -> stringResource(R.string.main_list)
}

/** 排序默认方向：标题默认 A→Z（正序），日期默认最新在前，长度默认最长在前。 */
private fun defaultSortAscending(mode: String): Boolean = mode == SORT_TITLE

// Round-2：按文件名与时长自动分类（海报、文件页筛选、分类直达页共用）
private val EPISODE_PATTERN = Regex("(?i)(S\\d{1,2}E\\d{1,2}|\\bE\\d{1,3}\\b|第\\s*\\d+\\s*集|全\\s*\\d+\\s*集)")
private const val MOVIE_MIN_DURATION_MS = 4_200_000L // 70 分钟
private fun classifyMedia(item: LibraryMedia): String {
    if (!item.mime.startsWith("video/")) return FILTER_OTHER
    if (EPISODE_PATTERN.containsMatchIn(item.name)) return FILTER_TV_SHOWS
    return if (item.duration >= MOVIE_MIN_DURATION_MS) FILTER_MOVIES else FILTER_TV_SHOWS
}

@RequiresApi(29)
private fun recoverableSecurityIntentSender(error: Exception): android.content.IntentSender? {
    val recoverable = error as? android.app.RecoverableSecurityException ?: return null
    return recoverable.userAction.actionIntent.intentSender
}

class MainActivity : ComponentActivity() {
    // 应用内语言：套上设置里选的 Locale（跟随系统时原样返回）
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(wrapWithAppLocale(newBase))
    }

    // Manifest 声明了 configChanges，旋转不重建：新配置由系统下发，
    // 方向等字段实时更新；这里只兜底把所选语言钉回去（见 AppLocale）。
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        reapplyAppLocale(this)
    }

    var playerActive by mutableStateOf(false)
    var pipMode by mutableStateOf(false)
    // 后台播放开着时按 Home 不进画中画，只让音频在后台继续
    var backgroundAudioActive by mutableStateOf(false)
    var pendingPlayUri by mutableStateOf<String?>(null)
    var pipAspectRatio by mutableStateOf(android.util.Rational(16, 9))
    var pipPlaying by mutableStateOf(true)
    var pipSourceRectHint: android.graphics.Rect? = null

    fun updatePipAspect(ratio: android.util.Rational) {
        val rawAspect = ratio.numerator.toFloat() / ratio.denominator
        if (!rawAspect.isFinite() || rawAspect <= 0f) return
        // PiP 系统比例范围 0.42..2.39，超出钳到边界不丢弃
        val aspect = rawAspect.coerceIn(0.42f, 2.39f)
        val width = 1000
        val height = (width / aspect).toInt().coerceIn(420, 2380)
        pipAspectRatio = android.util.Rational(width, height)
        refreshPipParams()
    }

    // PiP 小窗按钮刷新：播放/暂停图标随状态变；进 PiP、切歌/暂停、画面比例变时都调
    fun refreshPipParams() {
        if (pipMode && android.os.Build.VERSION.SDK_INT >= 26) {
            runCatching { setPictureInPictureParams(buildPipParams(this, pipAspectRatio, pipPlaying, pipSourceRectHint)) }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (playerActive && !backgroundAudioActive && android.os.Build.VERSION.SDK_INT >= 26) {
            enterPictureInPictureMode(buildPipParams(this, pipAspectRatio, pipPlaying, pipSourceRectHint))
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // singleTop 下点桌面图标复用同一实例：不重置到首页；
        // 只有带新地址时才切过去，否则保持当前播放页
        intent.dataString?.let { pendingPlayUri = it }
    }

    override fun onStop() {
        if (pipMode && !isChangingConfigurations) {
            playerActive = false
            pipMode = false
            finish()
        } else if (isFinishing) {
            playerActive = false
            pipMode = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        playerActive = false
        pipMode = false
        super.onDestroy()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pipMode = isInPictureInPictureMode
        if (isInPictureInPictureMode) refreshPipParams()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent?.dataString
        val appContext = this
        setContent {
            // 主题：读 player_settings 的 app_theme（dark/light），切换时整棵树重组
            var themeMode by remember { mutableStateOf(readThemeMode(appContext)) }
            val themeColors = if (themeMode == THEME_LIGHT) LightThemeColors else DarkThemeColors
            CompositionLocalProvider(LocalThemeColors provides themeColors) {
                MaterialTheme(
                    colorScheme = if (themeMode == THEME_LIGHT) lightColorScheme(
                        primary = themeColors.accent,
                        background = themeColors.bg,
                        surface = themeColors.panel,
                        onBackground = themeColors.text,
                        onSurface = themeColors.text
                    ) else darkColorScheme(
                        primary = themeColors.accent,
                        background = themeColors.bg,
                        surface = themeColors.panel,
                        onBackground = themeColors.text,
                        onSurface = themeColors.text
                    )
                ) {
                    MyPlayerApp(
                        initialUri = incoming,
                        themeMode = themeMode,
                        onThemeChange = { newMode ->
                            themeMode = newMode
                            appContext.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE).edit().putString(THEME_PREF_KEY, newMode).apply()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun MyPlayerApp(initialUri: String?, themeMode: String, onThemeChange: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableStateOf(TAB_HOME) }
    var currentUri by remember { mutableStateOf(initialUri) }
    var resumePositionMs by remember { mutableLongStateOf(0L) }
    // 当前播放队列：默认（null）是 library 里的视频；隐藏空间播放时传私密视频列表
    var currentQueue by remember { mutableStateOf<List<String>?>(null) }
    fun playUri(uri: String, positionMs: Long = 0L, queue: List<String>? = null) {
        resumePositionMs = positionMs
        currentUri = uri
        currentQueue = queue
    }
    val activity = context as? MainActivity
    LaunchedEffect(activity?.pendingPlayUri) {
        activity?.pendingPlayUri?.let { uri ->
            activity.pendingPlayUri = null
            playUri(uri)
        }
    }
    var requestedMediaFilter by remember { mutableStateOf(FILTER_ALL) }
    SideEffect { (context as? MainActivity)?.playerActive = currentUri != null }
    var library by remember { mutableStateOf<List<LibraryMedia>>(emptyList()) }
    // 列表设置：文件夹显隐存在 media_library，与文件页“排除此文件夹”共用 excluded_folders
    val libraryPrefs = remember { context.getSharedPreferences("media_library", android.content.Context.MODE_PRIVATE) }
    var allLibrary by remember { mutableStateOf<List<LibraryMedia>>(emptyList()) }
    var hiddenFolders by remember { mutableStateOf(libraryPrefs.getStringSet("excluded_folders", emptySet())?.toSet() ?: emptySet()) }
    // 隐藏空间：私密视频的 uri 集合（private_space 偏好）；移入后从 library 里滤掉，只在隐藏空间页可见
    val privatePrefs = remember { context.getSharedPreferences("private_space", android.content.Context.MODE_PRIVATE) }
    var privateUris by remember { mutableStateOf(privatePrefs.getStringSet("hidden_uris", emptySet())?.toSet() ?: emptySet()) }
    // 改名隐藏的记录（新方式）；privateUris 里的旧记录没有对应条目时按旧方式只在列表里隐藏
    var privateRecords by remember { mutableStateOf(readPrivateRecords(privatePrefs)) }
    var removedFolders by remember { mutableStateOf(libraryPrefs.getStringSet("removed_folders", emptySet())?.toSet() ?: emptySet()) }
    var addedFolders by remember { mutableStateOf(libraryPrefs.getStringSet("added_folders", emptySet())?.toSet() ?: emptySet()) }
    var nomediaFolders by remember { mutableStateOf<Set<String>>(emptySet()) }
    var excludeMusic by remember { mutableStateOf(libraryPrefs.getBoolean("exclude_music", false)) }
    var settingsPage by remember { mutableStateOf("main") }
    fun applyLibraryFilter() {
        fun excluded(folder: String, set: Set<String>) = set.any { folder == it || folder.startsWith("$it/") }
        library = allLibrary.filter { item ->
            !excluded(item.folder, hiddenFolders) && !excluded(item.folder, removedFolders) &&
                item.folder !in nomediaFolders && item.uri !in privateUris &&
                !(excludeMusic && item.mime.startsWith("audio/"))
        }
    }
    fun setPrivate(uris: List<String>, hidden: Boolean) {
        privateUris = if (hidden) privateUris + uris else privateUris - uris.toSet()
        privatePrefs.edit().putStringSet("hidden_uris", privateUris).apply()
        applyLibraryFilter()
    }
    fun setFolderHidden(folder: String, hidden: Boolean) {
        hiddenFolders = if (hidden) hiddenFolders + folder
            else hiddenFolders.filterNot { folder == it || folder.startsWith("$it/") }.toSet()
        libraryPrefs.edit().putStringSet("excluded_folders", hiddenFolders).apply()
        applyLibraryFilter()
    }
    fun removeFolder(folder: String) {
        removedFolders = removedFolders + folder
        hiddenFolders = hiddenFolders - folder
        addedFolders = addedFolders - folder
        libraryPrefs.edit().putStringSet("removed_folders", removedFolders).putStringSet("excluded_folders", hiddenFolders).putStringSet("added_folders", addedFolders).apply()
        applyLibraryFilter()
    }
    fun addFolder(folder: String) {
        removedFolders = removedFolders - folder
        hiddenFolders = hiddenFolders - folder
        addedFolders = addedFolders + folder
        libraryPrefs.edit().putStringSet("removed_folders", removedFolders).putStringSet("excluded_folders", hiddenFolders).putStringSet("added_folders", addedFolders).apply()
        applyLibraryFilter()
    }
    var scanMessage by remember { mutableStateOf(context.getString(R.string.main_library_not_scanned)) }
    var scanning by remember { mutableStateOf(false) }
    val mediaPermissions = remember {
        if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    fun refreshLibrary() {
        if (scanning) return
        // 同步置位再 launch：放协程里设的话连点两次都过得了防重入检查
        scanning = true
        scanMessage = context.getString(R.string.main_scanning_library)
        scope.launch {
            try {
            withContext(Dispatchers.IO) {
                val roots = mutableListOf(Environment.getExternalStorageDirectory().absolutePath)
                runCatching {
                    context.getExternalFilesDirs(null).forEach { dir ->
                        dir?.absolutePath?.substringBefore("/Android/")?.let { if (it !in roots) roots.add(it) }
                    }
                }
                runCatching { MediaScannerConnection.scanFile(context, roots.toTypedArray(), null, null) }
                delay(1500)
            }
            val (scanned, nomedia) = withContext(Dispatchers.IO) {
                val scanned = scanMediaLibrary(context)
                val respectNomedia = context.getSharedPreferences("list_settings", android.content.Context.MODE_PRIVATE).getBoolean("respect_nomedia", true)
                val nomedia = if (respectNomedia) scanned.map { it.folder }.toSet().filter { folderHasNomedia(it) }.toSet() else emptySet()
                scanned to nomedia
            }
            allLibrary = scanned
            nomediaFolders = nomedia

            // 清理失效的本地播放历史。网络地址不做存在性检查，避免误删网络播放记录。
            withContext(Dispatchers.IO) {
                val prefs = context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE)
                fun localUriStillExists(value: String): Boolean? {
                    val uri = runCatching { android.net.Uri.parse(value) }.getOrNull() ?: return null
                    return when (uri.scheme) {
                        "file" -> runCatching { java.io.File(uri.path ?: return@runCatching false).exists() }.getOrNull()
                        "content" -> runCatching {
                            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } ?: false
                        }.getOrNull()
                        else -> null // http/https/ftp 等远程地址保留
                    }
                }
                val stored = readPlaybackHistory(prefs.getString("items", "[]"))
                val validHistory = stored.filter { entry -> localUriStillExists(entry.uri) != false }
                if (validHistory.size != stored.size) {
                    prefs.edit().putString("items", writePlaybackHistory(validHistory)).apply()
                }
                val latestUri = prefs.getString("uri", null)
                if (latestUri != null && localUriStillExists(latestUri) == false) {
                    prefs.edit().remove("uri").remove("name").remove("position").remove("duration").apply()
                }
            }
            // 清理已被删除的改名隐藏记录（文件不存在时查询返回空）
            if (privateRecords.isNotEmpty()) {
                val alive = withContext(Dispatchers.IO) {
                    privateRecords.filter { record ->
                        if (record.uri.startsWith("file://")) {
                            java.io.File(android.net.Uri.parse(record.uri).path ?: "").exists()
                        } else {
                            runCatching {
                                context.contentResolver.query(android.net.Uri.parse(record.uri), arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } == true
                            }.getOrDefault(false)
                        }
                    }
                }
                if (alive.size != privateRecords.size) {
                    privateRecords = alive
                    writePrivateRecords(privatePrefs, alive)
                }
            }
            applyLibraryFilter()
            scanMessage = context.getString(R.string.main_scanned_media_files, library.size)
            } finally {
                scanning = false
            }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) refreshLibrary()
        else scanMessage = context.getString(R.string.main_no_media_permission)
    }
    // Round-2：删除与改名提升到 MyPlayerApp，供文件页与分类直达页共用
    var fileOpMessage by remember { mutableStateOf<String?>(null) }
    var pendingAuthDeletes by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var pendingDeleteUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingAuthSender by remember { mutableStateOf<android.content.IntentSender?>(null) }

    // 删除确认后立即同步清理播放历史，不再依赖媒体库扫描或 ContentResolver 二次查询。
    // 这样即使删除后原 content:// URI 已失效、查询抛错，历史记录也不会残留。
    fun cleanupDeletedPlaybackHistory(deletedUris: List<String>) {
        val removed = deletedUris.toSet()
        if (removed.isEmpty()) return
        val prefs = context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE)
        val stored = readPlaybackHistory(prefs.getString("items", "[]"))
        val valid = stored.filterNot { it.uri in removed }
        val editor = prefs.edit()
        if (valid.size != stored.size) editor.putString("items", writePlaybackHistory(valid))
        if (prefs.getString("uri", null)?.let { it in removed } == true) {
            editor.remove("uri").remove("name").remove("position").remove("duration")
        }
        editor.apply()
    }

    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            var queue = pendingAuthDeletes
            val deletedNow = mutableListOf<String>()
            var blockedSender: android.content.IntentSender? = null
            while (queue.isNotEmpty()) {
                val next = queue.first()
                try {
                    if (context.contentResolver.delete(next, null, null) > 0) deletedNow += next.toString()
                    queue = queue.drop(1)
                } catch (e: Exception) {
                    val sender = if (Build.VERSION.SDK_INT >= 29) recoverableSecurityIntentSender(e) else null
                    if (sender != null) {
                        blockedSender = sender
                        break
                    }
                    queue = queue.drop(1)
                }
            }
            cleanupDeletedPlaybackHistory(deletedNow)
            pendingAuthDeletes = queue
            if (blockedSender != null) {
                pendingAuthSender = blockedSender
            } else {
                // Android 11+ 的系统删除请求在授权成功后已完成；Android 10 的授权队列在此逐项重试。
                cleanupDeletedPlaybackHistory(pendingDeleteUris)
                pendingDeleteUris = emptyList()
                // 删除成功不弹确认框，列表刷新本身就是反馈；失败/未授权仍走 fileOpMessage 提示。
                refreshLibrary()
            }
        } else {
            fileOpMessage = context.getString(R.string.main_delete_not_authorized) + if (pendingAuthDeletes.isNotEmpty()) context.getString(R.string.main_files_still_unhandled, pendingAuthDeletes.size) else ""
            pendingAuthDeletes = emptyList()
            pendingDeleteUris = emptyList()
            refreshLibrary()
        }
    }
    LaunchedEffect(pendingAuthSender) {
        pendingAuthSender?.let { sender ->
            pendingAuthSender = null
            deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
        }
    }
    fun requestDelete(uris: List<String>) {
        val parsed = uris.map { android.net.Uri.parse(it) }
        if (parsed.isEmpty()) {
            fileOpMessage = context.getString(R.string.main_no_files_to_delete)
            return
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                pendingDeleteUris = parsed.map { it.toString() }
                val request = MediaStore.createDeleteRequest(context.contentResolver, parsed)
                deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
            } else if (android.os.Build.VERSION.SDK_INT == 29) {
                val deletedUris = mutableListOf<String>()
                val needsAuth = mutableListOf<android.net.Uri>()
                var firstBlockedSender: android.content.IntentSender? = null
                for (uri in parsed) {
                    try {
                        if (context.contentResolver.delete(uri, null, null) > 0) deletedUris += uri.toString()
                    } catch (e: Exception) {
                        val sender = recoverableSecurityIntentSender(e) ?: throw e
                        if (firstBlockedSender == null) firstBlockedSender = sender
                        needsAuth += uri
                    }
                }
                cleanupDeletedPlaybackHistory(deletedUris)
                if (needsAuth.isEmpty()) {
                    if (deletedUris.isEmpty()) fileOpMessage = context.getString(R.string.main_no_files_deleted)
                    refreshLibrary()
                } else {
                    pendingAuthDeletes = needsAuth
                    pendingDeleteUris = emptyList()
                    deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(firstBlockedSender!!).build())
                }
            } else {
                val deletedUris = mutableListOf<String>()
                parsed.forEach { uri ->
                    if (context.contentResolver.delete(uri, null, null) > 0) deletedUris += uri.toString()
                }
                cleanupDeletedPlaybackHistory(deletedUris)
                if (deletedUris.isEmpty()) fileOpMessage = context.getString(R.string.main_no_files_deleted)
                refreshLibrary()
            }
        } catch (e: Exception) {
            fileOpMessage = context.getString(R.string.main_delete_failed_detail, e.localizedMessage ?: e.javaClass.simpleName)
        }
    }
    var pendingRename by remember { mutableStateOf<Pair<LibraryMedia, String>?>(null) }
    var pendingRenameSender by remember { mutableStateOf<android.content.IntentSender?>(null) }
    fun doRenameUpdate(item: LibraryMedia, newName: String): Boolean {
        val values = android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
        return try {
            context.contentResolver.update(android.net.Uri.parse(item.uri), values, null, null) > 0
        } catch (e: Exception) {
            val sender = if (Build.VERSION.SDK_INT >= 29) recoverableSecurityIntentSender(e) else null
            if (sender != null) {
                pendingRename = item to newName
                pendingRenameSender = sender
                false
            } else {
                fileOpMessage = context.getString(R.string.main_rename_failed_detail, e.localizedMessage ?: e.javaClass.simpleName)
                false
            }
        }
    }
    fun requestRename(item: LibraryMedia, rawName: String) {
        val clean = rawName.trim()
        if (clean.isEmpty() || clean == item.name) return
        val ext = item.name.substringAfterLast('.', "")
        val finalName = if (clean.contains('.')) clean else if (ext.isNotBlank()) "$clean.$ext" else clean
        if (doRenameUpdate(item, finalName)) {
            updatePlaybackName(context, item.uri, finalName)
            fileOpMessage = context.getString(R.string.main_renamed_to, finalName)
            refreshLibrary()
        }
    }
    val renameLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val pending = pendingRename
        pendingRename = null
        if (result.resultCode == android.app.Activity.RESULT_OK && pending != null) {
            if (doRenameUpdate(pending.first, pending.second)) {
                updatePlaybackName(context, pending.first.uri, pending.second)
                fileOpMessage = context.getString(R.string.main_renamed_to, pending.second)
                refreshLibrary()
            }
        } else if (pending != null) {
            fileOpMessage = context.getString(R.string.main_rename_not_authorized)
        }
    }
    LaunchedEffect(pendingRenameSender) {
        pendingRenameSender?.let { sender ->
            pendingRenameSender = null
            renameLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
        }
    }
    // 改名隐藏：隐藏时把扩展名改成 .myhide，媒体库/相册/其他播放器不再收录；
    // 移出时改回原名。改名需要系统授权（createWriteRequest 批量弹一次）。
    var pendingUnhide by remember { mutableStateOf<List<LibraryMedia>>(emptyList()) }
    var lastRenameError by remember { mutableStateOf("") }
    fun renameDisplayName(uri: String, newName: String, newMime: String, newRelativePath: String): Boolean {
        // 走文件集合 uri 改名并同步改 MIME 与目录：普通文件类型只允许放在 Download/Documents，
        // 留在 Movies 等目录改扩展名会被媒体库拒绝（2026-12-12 实测报错）。
        // 隐藏时移到同存储卷的 Download/.myhide，移出时搬回原目录；卡上文件留在卡上。
        val parsed = android.net.Uri.parse(uri)
        val id = parsed.lastPathSegment?.toLongOrNull()
        val volume = parsed.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: MediaStore.VOLUME_EXTERNAL
        val target = if (id != null && android.os.Build.VERSION.SDK_INT >= 29) {
            MediaStore.Files.getContentUri(volume, id)
        } else parsed
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
            if (newMime.isNotBlank()) put(MediaStore.MediaColumns.MIME_TYPE, newMime)
            if (newRelativePath.isNotBlank() && android.os.Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, newRelativePath)
            }
        }
        return try {
            val updated = context.contentResolver.update(target, values, null, null) > 0
            if (!updated) lastRenameError = context.getString(R.string.main_media_store_no_rows_updated)
            updated
        } catch (e: Exception) {
            lastRenameError = e.localizedMessage ?: e.javaClass.simpleName
            false
        }
    }
    // 所有文件访问（用户 2026-12-12 授权）：像 MX 私密文件夹一样直接移动改名，
    // 绕开媒体库的目录校验。隐藏落点：同存储卷 MyPlayer/.PRIVATE/原名.myhide
    fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
    fun openAllFilesSettings() {
        runCatching {
            context.startActivity(
                android.content.Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:${context.packageName}")
                )
            )
        }.onFailure {
            runCatching { context.startActivity(android.content.Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        }
    }
    fun queryDataPath(uri: String): String? = runCatching {
        context.contentResolver.query(android.net.Uri.parse(uri), arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()
    fun volumeRootOf(path: String): String {
        // /storage/emulated/0/... 或 /storage/XXXX-XXXX/...
        val parts = path.split('/').filter { it.isNotEmpty() }
        return when {
            parts.size >= 3 && parts[0] == "storage" && parts[1] == "emulated" -> "/storage/emulated/${parts[2]}"
            parts.size >= 2 && parts[0] == "storage" -> "/storage/${parts[1]}"
            else -> Environment.getExternalStorageDirectory().absolutePath
        }
    }
    fun scanPaths(vararg paths: String) {
        runCatching { MediaScannerConnection.scanFile(context, paths, null, null) }
    }
    // 成功返回记录（uri 换成隐藏文件的 file:// 地址），失败返回 null
    fun hideByFile(item: LibraryMedia): LibraryMedia? {
        val sourcePath = queryDataPath(item.uri) ?: run { lastRenameError = context.getString(R.string.main_file_path_not_found); return null }
        val source = java.io.File(sourcePath)
        if (!source.exists()) { lastRenameError = context.getString(R.string.main_file_not_found); return null }
        val dir = java.io.File(volumeRootOf(sourcePath), "MyPlayer/.PRIVATE")
        if (!dir.exists() && !dir.mkdirs()) { lastRenameError = context.getString(R.string.main_create_hidden_dir_failed); return null }
        runCatching { java.io.File(dir, ".nomedia").createNewFile() }
        var target = java.io.File(dir, item.name + HIDE_SUFFIX)
        var suffix = 1
        while (target.exists()) {
            target = java.io.File(dir, item.name + "." + suffix + HIDE_SUFFIX)
            suffix++
        }
        val moved = runCatching { source.renameTo(target) }.getOrDefault(false)
        if (!moved) { lastRenameError = context.getString(R.string.main_move_file_failed); return null }
        scanPaths(sourcePath, target.absolutePath)
        return item.copy(uri = android.net.Uri.fromFile(target).toString())
    }
    fun unhideByFile(record: LibraryMedia): Boolean {
        val hiddenPath = android.net.Uri.parse(record.uri).path ?: return false
        val source = java.io.File(hiddenPath)
        if (!source.exists()) { lastRenameError = context.getString(R.string.main_hidden_file_not_found); return false }
        val folder = record.folder.takeIf { it.isNotBlank() && it != DEVICE_MEDIA_FOLDER } ?: "Download"
        val dir = if (folder.startsWith("/storage/")) java.io.File(folder) else java.io.File(volumeRootOf(hiddenPath), folder)
        if (!dir.exists() && !dir.mkdirs()) { lastRenameError = context.getString(R.string.main_create_original_dir_failed); return false }
        var target = java.io.File(dir, record.name)
        var suffix = 1
        while (target.exists()) {
            val base = record.name.substringBeforeLast('.', record.name)
            val ext = record.name.substringAfterLast('.', "")
            target = java.io.File(dir, if (ext.isBlank()) "$base ($suffix)" else "$base ($suffix).$ext")
            suffix++
        }
        val moved = runCatching { source.renameTo(target) }.getOrDefault(false)
        if (!moved) { lastRenameError = context.getString(R.string.main_move_back_failed); return false }
        scanPaths(hiddenPath, target.absolutePath)
        return true
    }
    fun applyUnhide(items: List<LibraryMedia>) {
        val succeeded = items.filter { item -> renameDisplayName(item.uri, item.name, item.mime, item.folder.takeIf { it.isNotBlank() && it != DEVICE_MEDIA_FOLDER } ?: "Download") }
        if (succeeded.isNotEmpty()) {
            privateRecords = privateRecords.filter { record -> succeeded.none { it.uri == record.uri } }
            writePrivateRecords(privatePrefs, privateRecords)
            setPrivate(succeeded.map { it.uri }, false)
        }
        val failed = items.size - succeeded.size
        fileOpMessage = when {
            failed == 0 -> context.getString(R.string.main_moved_out_of_private_space, succeeded.size)
            succeeded.isEmpty() -> context.getString(R.string.main_move_out_failed_still_private, lastRenameError)
            else -> context.getString(R.string.main_moved_out_partial, succeeded.size, failed, lastRenameError)
        }
        refreshLibrary()
    }
    val unhideLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val pending = pendingUnhide
        pendingUnhide = emptyList()
        if (result.resultCode == android.app.Activity.RESULT_OK && pending.isNotEmpty()) applyUnhide(pending)
        else if (pending.isNotEmpty()) fileOpMessage = context.getString(R.string.main_unhide_not_authorized)
    }
    fun requestHide(uris: List<String>) {
        val items = allLibrary.filter { it.uri in uris }
        if (items.isEmpty()) return
        if (!hasAllFilesAccess()) {
            fileOpMessage = context.getString(R.string.main_hide_needs_all_files)
            openAllFilesSettings()
            return
        }
        val records = items.mapNotNull { hideByFile(it) }
        if (records.isNotEmpty()) {
            privateRecords = (privateRecords + records).distinctBy { it.uri }
            writePrivateRecords(privatePrefs, privateRecords)
            setPrivate(records.map { it.uri }, true)
        }
        val failedCount = items.size - records.size
        fileOpMessage = when {
            failedCount == 0 -> context.getString(R.string.main_hidden_files_detail, records.size)
            records.isEmpty() -> context.getString(R.string.main_hide_failed_detail, lastRenameError)
            else -> context.getString(R.string.main_hidden_partial, records.size, failedCount, lastRenameError)
        }
        refreshLibrary()
    }
    fun requestUnhide(uris: List<String>) {
        val allRecords = privateRecords.filter { it.uri in uris }
        val fileRecords = allRecords.filter { it.uri.startsWith("file://") }
        if (fileRecords.isNotEmpty()) {
            if (!hasAllFilesAccess()) {
                fileOpMessage = context.getString(R.string.main_unhide_needs_all_files)
                openAllFilesSettings()
                return
            }
            val succeeded = fileRecords.filter { unhideByFile(it) }
            if (succeeded.isNotEmpty()) {
                privateRecords = privateRecords.filter { record -> succeeded.none { it.uri == record.uri } }
                writePrivateRecords(privatePrefs, privateRecords)
                setPrivate(succeeded.map { it.uri }, false)
            }
            val failedCount = fileRecords.size - succeeded.size
            fileOpMessage = when {
                failedCount == 0 -> context.getString(R.string.main_moved_out_of_private_space_restored, succeeded.size)
                succeeded.isEmpty() -> context.getString(R.string.main_move_out_failed_still_private, lastRenameError)
                else -> context.getString(R.string.main_moved_out_partial, succeeded.size, failedCount, lastRenameError)
            }
            refreshLibrary()
            return
        }
        val records = allRecords
        val legacy = uris.filter { uri -> records.none { it.uri == uri } }
        if (legacy.isNotEmpty()) setPrivate(legacy, false)
        if (records.isEmpty()) {
            if (legacy.isNotEmpty()) fileOpMessage = context.getString(R.string.main_moved_out_of_private_space, legacy.size)
            return
        }
        val direct = records.filter { renameDisplayName(it.uri, it.name, it.mime, it.folder.takeIf { folder -> folder.isNotBlank() && folder != DEVICE_MEDIA_FOLDER } ?: "Download") }
        val needAuth = records - direct.toSet()
        if (direct.isNotEmpty()) {
            privateRecords = privateRecords.filter { record -> direct.none { it.uri == record.uri } }
            writePrivateRecords(privatePrefs, privateRecords)
            setPrivate(direct.map { it.uri }, false)
        }
        if (needAuth.isEmpty()) {
            fileOpMessage = context.getString(R.string.main_moved_out_of_private_space, direct.size + legacy.size)
            refreshLibrary()
        } else if (android.os.Build.VERSION.SDK_INT >= 30) {
            pendingUnhide = needAuth
            val request = MediaStore.createWriteRequest(context.contentResolver, needAuth.map { android.net.Uri.parse(it.uri) })
            unhideLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
        } else {
            fileOpMessage = context.getString(R.string.main_unhide_failed_not_authorized)
            refreshLibrary()
        }
    }
    // 忘记 PIN 重置：先把隐藏的文件全部移回正常列表（改名的改回原名）。
    // S-03：全部移出成功才清 PIN——顺序反了会在无stringResource(R.string.main_all_files_access)授权时留下
    // "无锁隐藏空间"中间态（PIN 已清、文件还在隐藏）。
    fun resetPrivatePin() {
        val hiddenNow = privateUris.size
        requestUnhide(privateUris.toList())
        if (privateUris.isEmpty()) {
            writePinHash(context, null)
            fileOpMessage = if (hiddenNow == 0) context.getString(R.string.main_pin_reset_done) else context.getString(R.string.main_pin_reset_restored_files, hiddenNow)
        } else {
            fileOpMessage = context.getString(R.string.main_pin_reset_blocked)
        }
    }
    LaunchedEffect(Unit) {
        // 后台预拼 CA 证书包，播放页同步初始化不卡主线程
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.example.myplayer.player.MpvPlayer().prepareCaBundle(context) }
        }
        if (mediaPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) {
            refreshLibrary()
        } else permissionLauncher.launch(mediaPermissions)
    }
    var showUrlDialog by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var urlError by remember { mutableStateOf<String?>(null) }
    var selectedSetting by remember { mutableStateOf<String?>(null) }
    var showMpvConfEditor by remember { mutableStateOf(false) }
    var showLauncherIconDialog by remember { mutableStateOf(false) }
    var mpvConfDraft by remember { mutableStateOf("") }
    var mpvConfMessage by remember { mutableStateOf<String?>(null) }
    val openSetting: (String) -> Unit = { setting ->
        if (setting == SETTING_ADVANCED) {
            mpvConfDraft = readMpvConf(context)
            showMpvConfEditor = true
        } else if (setting == SETTING_LAUNCHER_ICON) {
            showLauncherIconDialog = true
        } else if (setting == SETTING_LIST) {
            settingsPage = "list"
        } else if (setting == SETTING_HELP_DOC) {
            // 帮助文档页挂在“设置”标签下，首页“专业播放”点进来要先切过去
            settingsPage = "helpdoc"
            selectedTab = TAB_SETTINGS
        } else {
            selectedSetting = setting
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { playUri(it.toString()) }
    }
    val openVideoPicker = { filePicker.launch(arrayOf("video/*", "audio/*")) }
    // 文件夹添加：系统目录选择器，只取内置存储的相对路径（与 MediaStore 的 RELATIVE_PATH 对齐）
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { treeUri ->
            val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return@let
            if (!docId.startsWith("primary:")) {
                fileOpMessage = context.getString(R.string.main_internal_storage_only)
                return@let
            }
            val relative = docId.removePrefix("primary:").trimEnd('/')
            if (relative.isEmpty()) {
                fileOpMessage = context.getString(R.string.main_pick_subfolder)
                return@let
            }
            addFolder(relative)
        }
    }
    // 返回键：不在首页时先回首页（设置里的列表/文件夹页也直接回首页），在首页再按才退出
    BackHandler(enabled = currentUri == null && selectedTab != TAB_HOME) {
        selectedTab = TAB_HOME
        settingsPage = "main"
    }

    if (currentUri != null) {
        PlayerScreen(uri = currentUri!!, onBack = { currentUri = null; resumePositionMs = 0L }, queue = currentQueue ?: sortMediaItems(library.filter { it.mime.startsWith("video/") }, migrateSortMode(libraryPrefs.getString("sort_mode", null)), libraryPrefs.getBoolean("sort_ascending", true)).map { it.uri }, onSelectMedia = { playUri(it, 0L, currentQueue) }, resumePositionMs = resumePositionMs, onVideoAspectChanged = { (context as? MainActivity)?.updatePipAspect(it) }, onBackgroundAudioChanged = { enabled -> (context as? MainActivity)?.let { act -> act.backgroundAudioActive = enabled } }, onPlayingChanged = { playing -> (context as? MainActivity)?.let { act -> act.pipPlaying = playing; act.refreshPipParams() } }, pipAspectRatio = activity?.pipAspectRatio ?: android.util.Rational(16, 9), initialAspect = (allLibrary.firstOrNull { it.uri == currentUri } ?: library.firstOrNull { it.uri == currentUri })?.let { if (it.width > 0 && it.height > 0) it.width.toFloat() / it.height else 0f } ?: 0f)
    } else {
        Scaffold(
            containerColor = Bg,
            bottomBar = {
                NavigationBar(
                    containerColor = Panel,
                    contentColor = AppTheme.colors.text
                ) {
                    listOf(TAB_HOME, TAB_FILES, TAB_NETWORK, TAB_SETTINGS).forEach { tab ->
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab; if (tab != TAB_SETTINGS) settingsPage = "main" },
                            icon = {
                                Icon(
                                    imageVector = when (tab) {
                                        TAB_HOME -> Icons.Outlined.Home
                                        TAB_FILES -> Icons.Outlined.Folder
                                        TAB_NETWORK -> Icons.Outlined.Public
                                        else -> Icons.Outlined.Settings
                                    },
                                    contentDescription = mainTabLabel(tab),
                                    modifier = Modifier.size(24.dp)
                                )
                            },
                            label = { Text(mainTabLabel(tab)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Accent,
                                selectedTextColor = Accent,
                                indicatorColor = Accent.copy(alpha = 0.13f),
                                unselectedIconColor = Muted,
                                unselectedTextColor = Muted
                            )
                        )
                    }
                }
            }
        ) { padding ->
            val privateMedia = (privateRecords + allLibrary.filter { it.uri in privateUris && privateRecords.none { record -> record.uri == it.uri } }).distinctBy { it.uri }
            when (selectedTab) {
                TAB_HOME -> HomeScreen(
                    modifier = Modifier.padding(padding),
                    onOpenUrl = { showUrlDialog = true },
                    onOpenLocal = { selectedTab = TAB_FILES; openVideoPicker() },
                    onOpenCategory = { requestedMediaFilter = it; selectedTab = TAB_CATEGORY },
                    onPlayHistory = { uri, positionMs -> playUri(uri, positionMs) },
                    onOpenSetting = openSetting,
                    library = library,
                    privateUris = privateUris,
                    privateNames = privateRecords.map { it.name }.toSet(),
                    onOpenPrivateSpace = { selectedTab = TAB_PRIVATE },
                    onResetPrivatePin = { resetPrivatePin() },
                    onHideMedia = { requestHide(it) },
                    requestDelete = { requestDelete(it) },
                    requestRename = { item, name -> requestRename(item, name) }
                )
                TAB_CATEGORY -> CategoryScreen(
                    modifier = Modifier.padding(padding), media = library, filter = requestedMediaFilter,
                    onPlay = { playUri(it) }, onScan = { if (mediaPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) refreshLibrary() else permissionLauncher.launch(mediaPermissions) },
                    requestDelete = { requestDelete(it) }, requestRename = { item, name -> requestRename(item, name) },
                    onHideMedia = { requestHide(it) }
                )
                TAB_PRIVATE -> PrivateSpaceScreen(
                    modifier = Modifier.padding(padding), media = privateMedia,
                    onPlay = { playUri(it, 0L, privateMedia.filter { item -> item.mime.startsWith("video/") }.map { it.uri }) },
                    onUnhide = { requestUnhide(it) },
                    requestDelete = { requestDelete(it) }
                )
                TAB_FILES -> FileSection(
                    modifier = Modifier.padding(padding), media = library, status = scanMessage,
                    onScan = { if (mediaPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) refreshLibrary() else permissionLauncher.launch(mediaPermissions) },
                    onPick = openVideoPicker, onPlay = { playUri(it) }, initialFilter = FILTER_ALL,
                    requestDelete = { requestDelete(it) }, requestRename = { item, name -> requestRename(item, name) },
                    onHideMedia = { requestHide(it) },
                    hiddenFolders = hiddenFolders, onExcludeFolder = { folder -> setFolderHidden(folder, true) }
                )
                TAB_NETWORK -> NetworkScreen(
                    modifier = Modifier.padding(padding),
                    onPlay = { playUri(it) }
                )
                TAB_SETTINGS -> when (settingsPage) {
                    "list" -> ListSettingsPage(
                        modifier = Modifier.padding(padding),
                        onBack = { settingsPage = "main" },
                        onOpenFolders = { settingsPage = "folders" },
                        onOpenSubtitleFolders = { settingsPage = "subtitle_folders" },
                        onRescan = { refreshLibrary() }
                    )
                    "subtitle_folders" -> SubtitleFoldersPage(
                        modifier = Modifier.padding(padding),
                        onBack = { settingsPage = "list" }
                    )
                    "folders" -> FolderPickerPage(
                        modifier = Modifier.padding(padding),
                        folders = ((allLibrary.map { it.folder }.toSet() + addedFolders) - removedFolders).sorted(),
                        hiddenFolders = hiddenFolders,
                        onBack = { settingsPage = "list" },
                        onToggleHidden = { selected -> val snapshot = hiddenFolders; selected.forEach { folder -> setFolderHidden(folder, folder !in snapshot) } },
                        onRemove = { selected -> selected.forEach { folder -> removeFolder(folder) } },
                        onAdd = { folderPicker.launch(null) },
                        onRefresh = { refreshLibrary() },
                        excludeMusic = excludeMusic,
                        onExcludeMusicChange = { value ->
                            excludeMusic = value
                            libraryPrefs.edit().putBoolean("exclude_music", value).apply()
                            applyLibraryFilter()
                        }
                    )
                    "helpdoc" -> HelpDocPage(
                        modifier = Modifier.padding(padding),
                        onBack = { settingsPage = "main" }
                    )
                    else -> SettingsSection(
                        modifier = Modifier.padding(padding),
                        onSelect = openSetting
                    )
                }
                else -> HomeScreen(
                    modifier = Modifier.padding(padding),
                    onOpenUrl = { showUrlDialog = true },
                    onOpenLocal = { selectedTab = TAB_FILES; openVideoPicker() },
                    onOpenCategory = { requestedMediaFilter = it; selectedTab = TAB_CATEGORY },
                    onPlayHistory = { uri, positionMs -> playUri(uri, positionMs) },
                    onOpenSetting = openSetting,
                    library = library,
                    privateUris = privateUris,
                    privateNames = privateRecords.map { it.name }.toSet(),
                    onOpenPrivateSpace = { selectedTab = TAB_PRIVATE },
                    onResetPrivatePin = { resetPrivatePin() },
                    onHideMedia = { requestHide(it) },
                    requestDelete = { requestDelete(it) },
                    requestRename = { item, name -> requestRename(item, name) }
                )
            }
        }
    }

    selectedSetting?.let { setting ->
        val choices = when (setting) {
            SETTING_DECODER -> listOf(R.string.main_auto to "auto-safe", R.string.main_hardware_decoder to "mediacodec-copy", R.string.main_software_decoder to "no")
            SETTING_SUBTITLES -> listOf(R.string.main_subtitle_smaller to "0.8", R.string.main_standard to "1.0", R.string.main_subtitle_larger to "1.3", R.string.main_subtitle_extra_large to "1.6")
            SETTING_PLAYBACK_SPEED -> emptyList()
            SETTING_DEFAULT_ORIENTATION -> listOf(R.string.main_auto to "auto", R.string.main_landscape to "landscape", R.string.main_portrait to "portrait")
            SETTING_THEME -> listOf(R.string.main_dark to THEME_DARK, R.string.main_light_lines to THEME_LIGHT)
            SETTING_LANGUAGE -> listOf(R.string.main_language_follow_system to LANGUAGE_SYSTEM, R.string.main_language_zh to LANGUAGE_ZH, R.string.main_language_en to LANGUAGE_EN)
            else -> listOf(R.string.main_auto_aspect_ratio to "no", R.string.main_force_16_9 to "16:9", R.string.main_force_4_3 to "4:3")
        }
        val prefKey = when (setting) {
            SETTING_DECODER -> "hwdec"
            SETTING_SUBTITLES -> "sub-scale"
            SETTING_PLAYBACK_SPEED -> "speed"
            SETTING_DEFAULT_ORIENTATION -> "default-orientation"
            SETTING_THEME -> THEME_PREF_KEY
            SETTING_LANGUAGE -> LANGUAGE_PREF_KEY
            else -> "video-aspect-override"
        }
        val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE)
        var longPressSpeed by remember(setting) {
            mutableFloatStateOf((prefs.getString("long-press-speed", "2.0")?.toFloatOrNull() ?: 2f).coerceIn(1.5f, 8f))
        }
        // 主题当前值读内存里的 themeMode（和 prefs 同步），播放速度默认 1.0×。
        val current = when (setting) {
            SETTING_THEME -> themeMode
            SETTING_LANGUAGE -> prefs.getString(prefKey, LANGUAGE_SYSTEM)
            SETTING_PLAYBACK_SPEED -> prefs.getString(prefKey, "1.0")
            SETTING_DEFAULT_ORIENTATION -> prefs.getString(prefKey, "auto")
            else -> prefs.getString(prefKey, null)
        }
        // 选中一项：主题走内存 state；语言存 prefs 后 recreate 即时生效（页面状态会重置回首页，
        // 切语言一般在设置页、不在播放中）；其余直接存 prefs
        val applyChoice: (String) -> Unit = { value ->
            when (setting) {
                SETTING_THEME -> onThemeChange(value)
                SETTING_LANGUAGE -> {
                    val changed = current != value
                    prefs.edit().putString(prefKey, value).apply()
                    selectedSetting = null
                    if (changed) activity?.recreate()
                }
                else -> prefs.edit().putString(prefKey, value).apply()
            }
            if (setting != SETTING_LANGUAGE) selectedSetting = null
        }
        AlertDialog(
            onDismissRequest = { selectedSetting = null },
            title = { Text(mainSettingTitle(setting)) },
            text = {
                Column {
                    choices.forEach { choice ->
                        Row(
                            Modifier.fillMaxWidth().clickable { applyChoice(choice.second) }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = current == choice.second, onClick = { applyChoice(choice.second) })
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(choice.first), color = AppTheme.colors.text)
                        }
                    }
                    if (setting == SETTING_PLAYBACK_SPEED) {
                        var speedValue by remember(setting) { mutableFloatStateOf((prefs.getString("speed", "1.0")?.toFloatOrNull() ?: 1f).coerceIn(0.25f, 3f)) }
                        Text(stringResource(R.string.main_current_value, String.format(java.util.Locale.US, "%.2f", speedValue)), color = AppTheme.colors.text, fontSize = 13.sp)
                        Slider(value = speedValue, onValueChange = { speedValue = it }, valueRange = 0.25f..3f,
                            onValueChangeFinished = { prefs.edit().putString("speed", String.format(java.util.Locale.US, "%.2f", speedValue)).apply() })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("0.25×", color = Muted, fontSize = 11.sp)
                            Text(stringResource(R.string.main_restore), color = Accent, fontSize = 12.sp, modifier = Modifier.clickable {
                                speedValue = 1f; prefs.edit().putString("speed", "1.0").apply()
                            }.padding(6.dp))
                            Text("3.0×", color = Muted, fontSize = 11.sp)
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text(stringResource(R.string.main_long_press_speed), color = AppTheme.colors.text, fontSize = 13.sp)
                        Text(stringResource(R.string.main_current_value, String.format(java.util.Locale.US, "%.1f", longPressSpeed)), color = AppTheme.colors.text, fontSize = 13.sp)
                        Slider(
                            value = longPressSpeed,
                            onValueChange = { longPressSpeed = it },
                            valueRange = 1.5f..8f,
                            steps = 12,
                            onValueChangeFinished = {
                                prefs.edit().putString("long-press-speed", String.format(java.util.Locale.US, "%.1f", longPressSpeed)).apply()
                            }
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("1.5×", color = Muted, fontSize = 11.sp)
                            Text("8.0×", color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedSetting = null }) { Text(stringResource(R.string.main_done)) } },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }

    if (showLauncherIconDialog) {
        val isLeaf = isLeafLauncherIcon(context)
        AlertDialog(
            onDismissRequest = { showLauncherIconDialog = false },
            title = { Text(stringResource(R.string.main_launcher_icon)) },
            text = {
                Column {
                    listOf(R.string.main_vector_icon to false, R.string.main_leaf_icon to true).forEach { choice ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                setLauncherIcon(context, choice.second)
                                showLauncherIconDialog = false
                            }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = isLeaf == choice.second, onClick = {
                                setLauncherIcon(context, choice.second)
                                showLauncherIconDialog = false
                            })
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(choice.first), color = AppTheme.colors.text)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.main_launcher_icon_refresh_hint), color = Muted, fontSize = 12.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showLauncherIconDialog = false }) { Text(stringResource(R.string.main_done)) } },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false; urlError = null },
            title = { Text(stringResource(R.string.main_open_network_media)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it; urlError = null },
                        label = { Text(stringResource(R.string.main_network_address_label)) },
                        placeholder = { Text("https://example.com/video.mp4") },
                        singleLine = true
                    )
                    urlError?.let { error ->
                        Spacer(Modifier.height(8.dp))
                        Text(error, color = Color(0xFFFF8888), fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = url.trim()
                    if (value.startsWith("http://") || value.startsWith("https://") || value.startsWith("ftp://")) {
                        urlError = null
                        playUri(value)
                        showUrlDialog = false
                    } else {
                        urlError = context.getString(R.string.main_url_must_start_with)
                    }
                }) { Text(stringResource(R.string.main_play)) }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false; urlError = null }) { Text(stringResource(R.string.main_cancel)) }
            },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }

    if (showMpvConfEditor) {
        AlertDialog(
            onDismissRequest = { showMpvConfEditor = false },
            title = { Text(stringResource(R.string.main_mpv_conf_params)) },
            text = {
                Column {
                    Text(stringResource(R.string.main_mpv_conf_note), color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = mpvConfDraft,
                        onValueChange = { mpvConfDraft = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 420.dp),
                        placeholder = { Text(stringResource(R.string.main_mpv_conf_example)) },
                        singleLine = false
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { java.io.File(context.filesDir, "mpv.conf").writeText(mpvConfDraft) }
                        .onSuccess { mpvConfMessage = context.getString(R.string.main_mpv_conf_saved) }
                        .onFailure { mpvConfMessage = context.getString(R.string.main_save_failed_detail, it.localizedMessage ?: it.javaClass.simpleName) }
                    showMpvConfEditor = false
                }) { Text(stringResource(R.string.main_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showMpvConfEditor = false }) { Text(stringResource(R.string.main_cancel)) }
            },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }
    mpvConfMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { mpvConfMessage = null },
            title = { Text(stringResource(R.string.main_advanced_settings)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { mpvConfMessage = null }) { Text(stringResource(R.string.main_ok)) } },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }
    fileOpMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { fileOpMessage = null },
            title = { Text(stringResource(R.string.main_file_operation)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { fileOpMessage = null }) { Text(stringResource(R.string.main_ok)) } },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeScreen(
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
    val recentPrefs = remember { context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE) }
    // 列表设置：是否在首页显示最近播放记录（继续播放卡片 + 播放记录入口）
    val listPrefs = remember { context.getSharedPreferences("list_settings", android.content.Context.MODE_PRIVATE) }
    val showLocalHistory = listPrefs.getBoolean("show_local_history", true)
    var recentUri by remember { mutableStateOf(recentPrefs.getString("uri", null)) }
    var recentName by remember { mutableStateOf(recentPrefs.getString("name", context.getString(R.string.main_recent_playback))) }
    var recentPosition by remember { mutableFloatStateOf(recentPrefs.getFloat("position", 0f)) }
    var history by remember { mutableStateOf(readPlaybackHistory(recentPrefs.getString("items", "[]"))) }
    LaunchedEffect(Unit) {
        recentUri = recentPrefs.getString("uri", null)
        recentName = recentPrefs.getString("name", context.getString(R.string.main_recent_playback))
        recentPosition = recentPrefs.getFloat("position", 0f)
    }
    // 媒体库扫描/删除完成后同步刷新首页的最近播放状态。
    LaunchedEffect(library) {
        recentUri = recentPrefs.getString("uri", null)
        recentName = recentPrefs.getString("name", context.getString(R.string.main_recent_playback))
        recentPosition = recentPrefs.getFloat("position", 0f)
        history = readPlaybackHistory(recentPrefs.getString("items", "[]"))
    }
    val spacePrefs = remember { context.getSharedPreferences("media_spaces", android.content.Context.MODE_PRIVATE) }
    var customSpaces by remember { mutableStateOf(spacePrefs.getStringSet("custom", emptySet())?.toList() ?: emptyList()) }
    var addSpace by remember { mutableStateOf(false) }
    var deleteSpace by remember { mutableStateOf<String?>(null) }
    var spaceName by remember { mutableStateOf("") }
    // 继续播放：优先用单条最近记录（每 5 秒更新）；没有时用记录里的最新一条
    // 隐藏空间的影片不出现在首页：最近播放是私密影片时，顺延到最新一条非私密记录
    val lastPlayed: PlaybackHistoryItem? = if (recentUri != null && recentUri !in privateUris && (recentName ?: "") !in privateNames) {
        val previous = history.firstOrNull { it.uri == recentUri }
        val recentDuration = recentPrefs.getFloat("duration", 0f).takeIf { it > 0f } ?: previous?.duration ?: 0f
        PlaybackHistoryItem(recentUri!!, recentName ?: context.getString(R.string.main_recent_playback), recentPosition,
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
    val movieItems = remember(library) { library.filter { classifyMedia(it) == FILTER_MOVIES } }
    val tvItems = remember(library) { library.filter { classifyMedia(it) == FILTER_TV_SHOWS } }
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
                Text(stringResource(R.string.main_tagline), color = Muted, fontSize = 12.sp)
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
            Text(stringResource(R.string.main_continue_playing), color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.main_playback_history_arrow), color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { history = readPlaybackHistory(recentPrefs.getString("items", "[]")); showHistory = true }.padding(6.dp))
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
                Text(lastPlayed?.name ?: stringResource(R.string.main_library_not_created), color = AppTheme.colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(5.dp))
                Text(if (lastPlayed != null) stringResource(R.string.main_last_played_resume, formatMediaDuration((lastPlayed.position * 1000).toLong())) else stringResource(R.string.main_no_history_random), color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(14.dp))
                val lastDurationMs = ((lastPlayed?.duration ?: 0f) * 1000).toLong().takeIf { it > 0L }
                    ?: library.firstOrNull { it.uri == lastPlayed?.uri }?.duration
                    ?: (recentPrefs.getFloat("duration", 0f) * 1000).toLong()
                val progress = if (lastPlayed != null && lastDurationMs > 0L) ((lastPlayed.position * 1000).toLong() / lastDurationMs.toFloat()).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(8.dp)).background(AppTheme.colors.text.copy(alpha = .14f))) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(Accent))
                }
                Spacer(Modifier.height(12.dp))
                Text(if (lastPlayed != null) stringResource(R.string.main_continue_playing_arrow) else stringResource(R.string.main_random_play_arrow), color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

            Spacer(Modifier.height(26.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.main_media_space), color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.main_explore_films), color = Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PosterItem(stringResource(R.string.main_movies), stringResource(R.string.main_movies), 0, movieItems.size, movieThumbUri) { onOpenCategory(FILTER_MOVIES) }
            PosterItem(stringResource(R.string.main_tv_shows), stringResource(R.string.main_tv_shows), 1, tvItems.size, tvThumbUri) { onOpenCategory(FILTER_TV_SHOWS) }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.main_custom_categories), color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.main_add_category), color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { addSpace = true }.padding(6.dp))
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(FILTER_ALL, FILTER_UNCATEGORIZED) + customSpaces).forEach { name ->
                Surface(
                    modifier = Modifier.combinedClickable(
                        onClick = { onOpenCategory(name) },
                        onLongClick = { if (name != FILTER_ALL && name != FILTER_UNCATEGORIZED) spaceAction = name }
                    ),
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Transparent,
                    border = androidx.compose.foundation.BorderStroke(1.dp, Muted.copy(alpha = 0.5f))
                ) {
                    Text(if (name == FILTER_ALL) stringResource(R.string.main_all_media) else mainFilterLabel(name), color = AppTheme.colors.text, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }

        Spacer(Modifier.height(25.dp))
        Text(stringResource(R.string.main_pro_playback), color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp)
        ) {
            val proItems = listOf(
                Triple("◈", R.string.main_hardware_software_decoder, SETTING_DECODER),
                Triple("▤", R.string.main_subtitle_settings, SETTING_SUBTITLES),
                Triple("◷", R.string.main_playback_speed, SETTING_PLAYBACK_SPEED),
                Triple("▱", R.string.main_default_orientation, SETTING_DEFAULT_ORIENTATION),
                Triple("⌘", R.string.main_mpv_conf_params, SETTING_ADVANCED),
                Triple("?", R.string.main_help_doc, SETTING_HELP_DOC)
            )
            proItems.forEachIndexed { index, item ->
                Row(Modifier.fillMaxWidth().clickable { onOpenSetting(item.third) }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.first, color = Accent, fontSize = 17.sp, modifier = Modifier.width(34.dp))
                    Text(stringResource(item.second), color = AppTheme.colors.textSecondary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("›", color = Muted, fontSize = 22.sp)
                }
                if (index != proItems.lastIndex) HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
            }
        }
    }
    if (showHistory) {
        AlertDialog(onDismissRequest = { showHistory = false }, title = { Text(stringResource(R.string.main_playback_history)) },
            text = { Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (history.isEmpty()) Text(stringResource(R.string.main_no_playback_history), color = Muted)
                history.filter { it.uri !in privateUris && it.name !in privateNames }.forEach { item -> Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).combinedClickable(
                        onClick = { showHistory = false; onPlayHistory(item.uri, (item.position * 1000).toLong()) },
                        onLongClick = { library.firstOrNull { it.uri == item.uri }?.let { actionTarget = it } }
                    )) { Text(item.name, color = AppTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(stringResource(R.string.main_played_to, formatMediaDuration((item.position * 1000).toLong())), color = Muted, fontSize = 11.sp) }
                    Text("×", color = Color(0xFFFF8888), fontSize = 22.sp, modifier = Modifier.clickable { history = history.filterNot { it.uri == item.uri }; recentPrefs.edit().putString("items", writePlaybackHistory(history)).apply(); if (recentUri == item.uri) { recentPrefs.edit().remove("uri").remove("name").remove("position").remove("duration").apply(); recentUri = null; recentName = null; recentPosition = 0f } }.padding(10.dp))
                }; HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f)) }
            } }, confirmButton = { TextButton(onClick = { history = emptyList(); recentPrefs.edit().putString("items", "[]").remove("uri").remove("name").remove("position").remove("duration").apply(); recentUri = null; recentName = null; recentPosition = 0f }) { Text(stringResource(R.string.main_clear_history)) } }, dismissButton = { TextButton(onClick = { showHistory = false }) { Text(stringResource(R.string.main_close)) } }, containerColor = Panel)
    }
    deleteSpace?.let { name ->
        AlertDialog(
            onDismissRequest = { deleteSpace = null },
            title = { Text(stringResource(R.string.main_delete_category)) },
            text = { Text(stringResource(R.string.main_delete_category_confirm, name)) },
            confirmButton = { TextButton(onClick = {
                customSpaces = customSpaces - name
                spacePrefs.edit().putStringSet("custom", customSpaces.toSet()).apply()
                removeMediaCategory(context, name)
                deleteSpace = null
            }) { Text(stringResource(R.string.main_delete), color = Color(0xFFFF7777)) } },
            dismissButton = { TextButton(onClick = { deleteSpace = null }) { Text(stringResource(R.string.main_cancel)) } },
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
                Text(stringResource(R.string.main_category_actions), color = AppTheme.colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("「${name}」", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp, bottom = 10.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { renameSpace = name; renameSpaceName = name; spaceAction = null }
                        .padding(vertical = 16.dp, horizontal = 4.dp)
                ) { Text(stringResource(R.string.main_rename), color = AppTheme.colors.text, fontSize = 15.sp) }
                HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { deleteSpace = name; spaceAction = null }
                        .padding(vertical = 16.dp, horizontal = 4.dp)
                ) { Text(stringResource(R.string.main_delete_category), color = Color(0xFFFF7777), fontSize = 15.sp) }
                Text(
                    stringResource(R.string.main_cancel),
                    color = Accent,
                    modifier = Modifier.align(Alignment.End).clickable { spaceAction = null }.padding(12.dp)
                )
            }
        }
    }
    renameSpace?.let { oldName ->
        AlertDialog(
            onDismissRequest = { renameSpace = null },
            title = { Text(stringResource(R.string.main_rename_category)) },
            text = { OutlinedTextField(value = renameSpaceName, onValueChange = { renameSpaceName = it }, label = { Text(stringResource(R.string.main_category_name)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                val value = renameSpaceName.trim()
                if (value.isNotEmpty() && value != oldName && value !in customSpaces) {
                    customSpaces = customSpaces.map { if (it == oldName) value else it }
                    spacePrefs.edit().putStringSet("custom", customSpaces.toSet()).apply()
                    renameMediaCategory(context, oldName, value)
                }
                renameSpace = null
            }) { Text(stringResource(R.string.main_ok)) } },
            dismissButton = { TextButton(onClick = { renameSpace = null }) { Text(stringResource(R.string.main_cancel)) } },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }
    if (addSpace) {
        AlertDialog(
            onDismissRequest = { addSpace = false; spaceName = "" },
            title = { Text(stringResource(R.string.main_add_media_category)) },
            text = { OutlinedTextField(value = spaceName, onValueChange = { spaceName = it }, label = { Text(stringResource(R.string.main_category_name)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                val value = spaceName.trim()
                if (value.isNotEmpty() && value !in customSpaces) {
                    customSpaces = customSpaces + value
                    spacePrefs.edit().putStringSet("custom", customSpaces.toSet()).apply()
                }
                addSpace = false; spaceName = ""
            }) { Text(stringResource(R.string.main_add)) } },
            dismissButton = { TextButton(onClick = { addSpace = false }) { Text(stringResource(R.string.main_cancel)) } },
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
            title = { Text(stringResource(R.string.main_hidden_menu)) },
            text = {
                Column {
                    Row(Modifier.fillMaxWidth().clickable { showHiddenMenu = false; pinMode = if (readPinHash(context) == null) "setup" else "verify" }.padding(vertical = 12.dp)) { Text(stringResource(R.string.main_private_space), color = AppTheme.colors.text) }
                    Text(stringResource(R.string.main_hidden_menu_hint), color = Muted, fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showHiddenMenu = false }) { Text(stringResource(R.string.main_close)) } },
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
            title = { Text(stringResource(R.string.main_reset_pin)) },
            text = { Text(stringResource(R.string.main_reset_pin_confirm)) },
            confirmButton = { TextButton(onClick = { showPinResetConfirm = false; pinMode = null; onResetPrivatePin() }) { Text(stringResource(R.string.main_reset), color = Color(0xFFFF7777)) } },
            dismissButton = { TextButton(onClick = { showPinResetConfirm = false }) { Text(stringResource(R.string.main_cancel)) } },
            containerColor = Panel
        )
    }
}


private fun naturalKey(name: String): String =
    Regex("\\d+").replace(name.lowercase()) { it.value.padStart(10, '0') }

private fun sortMediaItems(items: List<LibraryMedia>, mode: String, ascending: Boolean): List<LibraryMedia> {
    return when (mode) {
        SORT_DATE -> if (ascending) items.sortedWith(compareBy<LibraryMedia> { it.modified }.thenBy { it.name.lowercase() })
            else items.sortedWith(compareByDescending<LibraryMedia> { it.modified }.thenBy { it.name.lowercase() })
        SORT_LENGTH -> if (ascending) items.sortedWith(compareBy<LibraryMedia> { it.duration }.thenBy { it.name.lowercase() })
            else items.sortedWith(compareByDescending<LibraryMedia> { it.duration }.thenBy { it.name.lowercase() })
        else -> if (ascending) items.sortedBy { naturalKey(it.name) } else items.sortedByDescending { naturalKey(it.name) }
    }
}

@Composable
private fun ViewOptionTile(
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
private fun ViewOptionsDialog(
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
        SORT_DATE -> if (sortAscending) stringResource(R.string.main_sort_old) else stringResource(R.string.main_sort_new)
        SORT_LENGTH -> if (sortAscending) stringResource(R.string.main_sort_short) else stringResource(R.string.main_sort_long)
        else -> ""
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.main_done), color = Accent, fontWeight = FontWeight.Light) } },
        containerColor = Panel,
        titleContentColor = AppTheme.colors.text,
        textContentColor = AppTheme.colors.text,
        title = { Text(stringResource(R.string.main_view), fontWeight = FontWeight.Light) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (includeContentMode) Column(Modifier.weight(2f)) {
                        Text(stringResource(R.string.main_view_mode), color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.Light)
                        Row(Modifier.fillMaxWidth()) {
                            contentOptions.forEach { (key, icon) ->
                                ViewOptionTile(mainViewOptionLabel(key), icon, contentMode == key, Modifier.weight(1f)) { onContentMode(key) }
                            }
                        }
                    }
                    Column(Modifier.weight(if (includeContentMode) 3f else 1f)) {
                        Text(stringResource(R.string.main_layout), color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.Light)
                        Row(Modifier.fillMaxWidth()) {
                            layoutOptions.forEach { (key, icon) ->
                                ViewOptionTile(mainViewOptionLabel(key), icon, layoutMode == key, Modifier.weight(1f)) { onLayoutMode(key) }
                            }
                        }
                    }
                }
                HorizontalDivider(color = AppTheme.colors.border, modifier = Modifier.padding(vertical = 8.dp))
                Text(stringResource(R.string.main_sort), color = AppTheme.colors.text, fontSize = 19.sp, fontWeight = FontWeight.Light)
                sortOptions.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { (key, icon) ->
                            val label = mainViewOptionLabel(key)
                            val displayLabel = if (sortMode == key) "$label $sortDirectionLabel" else label
                            ViewOptionTile(displayLabel, icon, sortMode == key, Modifier.weight(1f)) { onSortMode(key) }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileSection(
    modifier: Modifier = Modifier, media: List<LibraryMedia>, status: String,
    onScan: () -> Unit, onPick: () -> Unit, onPlay: (String) -> Unit, initialFilter: String = FILTER_ALL,
    requestDelete: (List<String>) -> Unit = {}, requestRename: (LibraryMedia, String) -> Unit = { _, _ -> },
    hiddenFolders: Set<String> = emptySet(), onExcludeFolder: (String) -> Unit = {},
    onHideMedia: (List<String>) -> Unit = {}
) {
    var filter by remember(initialFilter) { mutableStateOf(initialFilter) }
    val context = LocalContext.current
    var searchText by remember { mutableStateOf("") }
    val categoryPrefs = remember { context.getSharedPreferences("media_spaces", android.content.Context.MODE_PRIVATE) }
    val customCategories = remember { categoryPrefs.getStringSet("custom", emptySet())?.toList() ?: emptyList() }
    val assignmentPrefs = remember { context.getSharedPreferences("media_space_assignments", android.content.Context.MODE_PRIVATE) }
    var assignmentVersion by remember { mutableIntStateOf(0) }
    val excludedPrefs = remember { context.getSharedPreferences("media_library", android.content.Context.MODE_PRIVATE) }
    val listPrefs = remember { context.getSharedPreferences("list_settings", android.content.Context.MODE_PRIVATE) }
    // 列表设置：点缩略图进多选、NEW 标签天数（文件页每次重进重读）
    val thumbnailSelect = listPrefs.getBoolean("thumbnail_select", false)
    val newLabelDays = listPrefs.getInt("new_label_days", 0)
    var folderAction by remember { mutableStateOf<String?>(null) }
    var contentMode by remember { mutableStateOf(migrateContentMode(excludedPrefs.getString("content_mode", null))) }
    var layoutMode by remember { mutableStateOf(migrateLayoutMode(excludedPrefs.getString("view_mode", null))) }
    var sortMode by remember { mutableStateOf(migrateSortMode(excludedPrefs.getString("sort_mode", null))) }
    var sortAscending by remember { mutableStateOf(excludedPrefs.getBoolean("sort_ascending", defaultSortAscending(sortMode))) }
    var showViewOptions by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<LibraryMedia?>(null) }
    // Round-2：删除与改名已提升到 MyPlayerApp（requestDelete / requestRename 参数）；文件夹默认收起并持久化
    var expandedFolders by remember { mutableStateOf(excludedPrefs.getStringSet("expanded_folders", emptySet())?.toSet() ?: emptySet()) }
    LaunchedEffect(expandedFolders) {
        excludedPrefs.edit().putStringSet("expanded_folders", expandedFolders).apply()
    }
    BackHandler(enabled = selectedUris.isNotEmpty()) { selectedUris = emptySet() }
    val grouped = remember(media, filter, hiddenFolders, searchText, assignmentVersion, contentMode, sortMode, sortAscending) {
        val filtered = media.asSequence()
            .filter { item -> item.folder !in hiddenFolders }
            .filter { item -> searchText.isBlank() || item.name.contains(searchText.trim(), ignoreCase = true) }
            .filter { item ->
                if (filter in customCategories) filter in (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet()) else if (filter == FILTER_UNCATEGORIZED) (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet()).isEmpty() else when (filter) {
                    FILTER_VIDEOS -> item.mime.startsWith("video/")
                    FILTER_AUDIO -> item.mime.startsWith("audio/")
                    FILTER_MOVIES -> classifyMedia(item) == FILTER_MOVIES
                    FILTER_TV_SHOWS -> classifyMedia(item) == FILTER_TV_SHOWS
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
            val scrollToLast = listPrefs.getBoolean("scroll_to_last_played", false)
            val lastUri = context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE).getString("uri", null)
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
            val idx = excludedPrefs.getInt("file_scroll_index", 0).coerceIn(0, maxOf(0, totalRows - 1))
            val off = excludedPrefs.getInt("file_scroll_offset", 0)
            if (idx > 0 || off > 0) listState.scrollToItem(idx, off)
            scrollRestored = true
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            excludedPrefs.edit()
                .putInt("file_scroll_index", listState.firstVisibleItemIndex)
                .putInt("file_scroll_offset", listState.firstVisibleItemScrollOffset)
                .apply()
        }
    }
    Column(modifier.fillMaxSize().background(Bg).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.main_media_files), color = AppTheme.colors.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text(status, color = Muted, fontSize = 11.sp)
            }
            Text(stringResource(R.string.main_view), color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { showViewOptions = true }.padding(10.dp))
            Text(stringResource(R.string.main_scan), color = Accent, modifier = Modifier.clickable { onScan() }.padding(10.dp))
            Text("＋", color = Accent, fontSize = 23.sp, modifier = Modifier.clickable { onPick() }.padding(8.dp))
        }
        OutlinedTextField(value = searchText, onValueChange = { searchText = it }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true, placeholder = { Text(stringResource(R.string.main_search_media_name)) }, leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.main_search), tint = Muted) })
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            (listOf(FILTER_ALL, FILTER_VIDEOS, FILTER_AUDIO, FILTER_MOVIES, FILTER_TV_SHOWS, FILTER_UNCATEGORIZED) + customCategories).forEach { value ->
                FilterChip(selected = filter == value, onClick = { filter = value }, label = { Text(mainFilterLabel(value)) })
            }
        }
        if (visibleCount == 0) {
            Column(
                Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(if (media.isEmpty()) stringResource(R.string.main_no_media_found) else stringResource(R.string.main_no_media_in_category), color = AppTheme.colors.text, fontSize = 18.sp)
                Text(stringResource(R.string.main_scan_after_permission_hint), color = Muted, fontSize = 12.sp)
                Button(onClick = onScan) { Text(stringResource(R.string.main_rescan)) }
                TextButton(onClick = onPick) { Text(stringResource(R.string.main_add_from_file_manager)) }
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
                            Text(if (folder == DEVICE_MEDIA_FOLDER) stringResource(R.string.player_device_media) else folder, color = AppTheme.colors.text, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.main_item_count, folderItems.size), color = Muted, fontSize = 11.sp)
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
                        when (layoutMode) {
                            LAYOUT_GRID -> {
                                items(folderItems.chunked(3), key = { row -> row.joinToString("|") { it.uri } }) { row ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        row.forEach { item ->
                                            Column(
                                                Modifier.weight(1f)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(if (item.uri in selectedUris) Accent.copy(alpha = .25f) else Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
                                                    .combinedClickable(onClick = { itemClick(item) }, onLongClick = { itemLongClick(item) })
                                                    .padding(8.dp)
                                            ) {
                                                VideoThumbnail(uri = item.uri, isVideo = item.mime.startsWith("video/"), modifier = Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(8.dp)).combinedClickable(onClick = { thumbClick(item) }, onLongClick = { itemLongClick(item) }))
                                                Spacer(Modifier.height(6.dp))
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(item.name, color = AppTheme.colors.text, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                                    if (isNewMedia(item, newLabelDays)) { Spacer(Modifier.width(4.dp)); NewBadge() }
                                                }
                                                Text(formatMediaDuration(item.duration), color = Muted, fontSize = 10.sp)
                                            }
                                        }
                                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                }
                            }
                            LAYOUT_THUMBNAIL -> {
                                items(folderItems, key = { it.uri }) { item ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (item.uri in selectedUris) Accent.copy(alpha = .25f) else Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
                                            .combinedClickable(onClick = { itemClick(item) }, onLongClick = { itemLongClick(item) })
                                            .padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        VideoThumbnail(uri = item.uri, isVideo = item.mime.startsWith("video/"), modifier = Modifier.size(96.dp, 54.dp).clip(RoundedCornerShape(8.dp)).combinedClickable(onClick = { thumbClick(item) }, onLongClick = { itemLongClick(item) }))
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(item.name, color = AppTheme.colors.text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                                if (isNewMedia(item, newLabelDays)) { Spacer(Modifier.width(4.dp)); NewBadge() }
                                            }
                                            Text(if (item.mime.startsWith("video/")) stringResource(R.string.main_video_duration, formatMediaDuration(item.duration)) else stringResource(R.string.main_audio), color = Muted, fontSize = 10.sp)
                                        }
                                    }
                                    HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
                                }
                            }
                            else -> {
                                items(folderItems, key = { it.uri }) { item ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (item.uri in selectedUris) Accent.copy(alpha = .25f) else Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
                                            .combinedClickable(onClick = { itemClick(item) }, onLongClick = { itemLongClick(item) })
                                            .padding(horizontal = 12.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            Modifier.width(34.dp).combinedClickable(onClick = { thumbClick(item) }, onLongClick = { itemLongClick(item) }),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = if (item.mime.startsWith("audio/")) Icons.Outlined.MusicNote else Icons.Outlined.PlayCircle,
                                                contentDescription = item.name,
                                                tint = Accent,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(item.name, color = AppTheme.colors.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                                if (isNewMedia(item, newLabelDays)) { Spacer(Modifier.width(4.dp)); NewBadge() }
                                            }
                                            Text(if (item.mime.startsWith("audio/")) stringResource(R.string.main_audio) else stringResource(R.string.main_videos), color = Muted, fontSize = 10.sp)
                                        }
                                        Text(formatMediaDuration(item.duration), color = Muted, fontSize = 10.sp)
                                    }
                                    HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
                                }
                            }
                        }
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
                onClear = { selectedUris = emptySet() },
                propertiesItem = media.firstOrNull { it.uri == selectedUris.firstOrNull() }
            )
        }
    }
    folderAction?.let { folder -> AlertDialog(onDismissRequest = { folderAction = null }, title = { Text(stringResource(R.string.main_folder_actions)) }, text = { Text(if (folder == DEVICE_MEDIA_FOLDER) stringResource(R.string.player_device_media) else folder) }, confirmButton = { TextButton(onClick = { val uris = media.filter { it.folder == folder }.map { it.uri }; folderAction = null; requestDelete(uris) }) { Text(stringResource(R.string.main_delete_folder_contents), color = Color(0xFFFF7777)) } }, dismissButton = { Row { TextButton(onClick = { onExcludeFolder(folder); folderAction = null }) { Text(stringResource(R.string.main_exclude_folder)) }; TextButton(onClick = { folderAction = null }) { Text(stringResource(R.string.main_cancel)) } } }, containerColor = Panel, titleContentColor = AppTheme.colors.text, textContentColor = Muted) }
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
            onContentMode = { value -> contentMode = value; excludedPrefs.edit().putString("content_mode", value).apply() },
            onLayoutMode = { value -> layoutMode = value; excludedPrefs.edit().putString("view_mode", value).apply() },
            onSortMode = { value ->
                if (value == sortMode) sortAscending = !sortAscending
                else { sortMode = value; sortAscending = defaultSortAscending(value) }
                excludedPrefs.edit().putString("sort_mode", sortMode).putBoolean("sort_ascending", sortAscending).apply()
            },
            onDismiss = { showViewOptions = false }
        )
    }

}

// Round-2：分类直达页，直接展示该分类内容，不经过文件页
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryScreen(
    modifier: Modifier = Modifier, media: List<LibraryMedia>, filter: String,
    onPlay: (String) -> Unit, onScan: () -> Unit,
    requestDelete: (List<String>) -> Unit = {}, requestRename: (LibraryMedia, String) -> Unit = { _, _ -> },
    onHideMedia: (List<String>) -> Unit = {}
) {
    val context = LocalContext.current
    val categoryPrefs = remember { context.getSharedPreferences("media_spaces", android.content.Context.MODE_PRIVATE) }
    val customCategories = remember { categoryPrefs.getStringSet("custom", emptySet())?.toList() ?: emptyList() }
    val assignmentPrefs = remember { context.getSharedPreferences("media_space_assignments", android.content.Context.MODE_PRIVATE) }
    var assignmentVersion by remember { mutableIntStateOf(0) }
    val libraryPrefs = remember { context.getSharedPreferences("media_library", android.content.Context.MODE_PRIVATE) }
    val listPrefs = remember { context.getSharedPreferences("list_settings", android.content.Context.MODE_PRIVATE) }
    // 列表设置：点缩略图进多选、NEW 标签天数
    val thumbnailSelect = listPrefs.getBoolean("thumbnail_select", false)
    val newLabelDays = listPrefs.getInt("new_label_days", 0)
    var layoutMode by remember { mutableStateOf(migrateLayoutMode(libraryPrefs.getString("view_mode", null))) }
    var sortMode by remember { mutableStateOf(migrateSortMode(libraryPrefs.getString("sort_mode", null))) }
    var sortAscending by remember { mutableStateOf(libraryPrefs.getBoolean("sort_ascending", defaultSortAscending(sortMode))) }
    var showViewOptions by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<LibraryMedia?>(null) }
    BackHandler(enabled = selectedUris.isNotEmpty()) { selectedUris = emptySet() }
    val items = remember(media, filter, assignmentVersion, sortMode, sortAscending) {
        sortMediaItems(media.filter { item ->
            if (filter in customCategories) filter in (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet())
            else if (filter == FILTER_UNCATEGORIZED) (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet()).isEmpty()
            else when (filter) {
                FILTER_VIDEOS -> item.mime.startsWith("video/")
                FILTER_AUDIO -> item.mime.startsWith("audio/")
                FILTER_MOVIES -> classifyMedia(item) == FILTER_MOVIES
                FILTER_TV_SHOWS -> classifyMedia(item) == FILTER_TV_SHOWS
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
            val legacyFilter = legacyCategoryScrollKey(filter)
            val idx = (if (libraryPrefs.contains("cat_scroll_index_$filter")) libraryPrefs.getInt("cat_scroll_index_$filter", 0) else libraryPrefs.getInt("cat_scroll_index_$legacyFilter", 0)).coerceIn(0, maxOf(0, catRows - 1))
            val off = if (libraryPrefs.contains("cat_scroll_offset_$filter")) libraryPrefs.getInt("cat_scroll_offset_$filter", 0) else libraryPrefs.getInt("cat_scroll_offset_$legacyFilter", 0)
            if (idx > 0 || off > 0) catListState.scrollToItem(idx, off)
            catRestoredFor = filter
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            libraryPrefs.edit()
                .putInt("cat_scroll_index_$filter", catListState.firstVisibleItemIndex)
                .putInt("cat_scroll_offset_$filter", catListState.firstVisibleItemScrollOffset)
                .apply()
        }
    }
    Box(modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (filter == FILTER_ALL) stringResource(R.string.main_all_media) else mainFilterLabel(filter), color = AppTheme.colors.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.main_total_media_count, items.size), color = Muted, fontSize = 11.sp)
            }
            Text(stringResource(R.string.main_view), color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { showViewOptions = true }.padding(10.dp))
        }
        if (items.isEmpty()) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.main_no_media_in_category), color = AppTheme.colors.text, fontSize = 18.sp)
                Text(stringResource(R.string.main_move_to_category_hint), color = Muted, fontSize = 12.sp)
                Button(onClick = onScan) { Text(stringResource(R.string.main_rescan)) }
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
                when (layoutMode) {
                    LAYOUT_GRID -> {
                        items(items.chunked(3), key = { row -> row.joinToString("|") { it.uri } }) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { item ->
                                    Column(
                                        Modifier.weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (item.uri in selectedUris) Accent.copy(alpha = .25f) else Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
                                            .combinedClickable(onClick = { itemClick(item) }, onLongClick = { itemLongClick(item) })
                                            .padding(8.dp)
                                    ) {
                                        VideoThumbnail(uri = item.uri, isVideo = item.mime.startsWith("video/"), modifier = Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(8.dp)).combinedClickable(onClick = { thumbClick(item) }, onLongClick = { itemLongClick(item) }))
                                        Spacer(Modifier.height(6.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(item.name, color = AppTheme.colors.text, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                            if (isNewMedia(item, newLabelDays)) { Spacer(Modifier.width(4.dp)); NewBadge() }
                                        }
                                        Text(formatMediaDuration(item.duration), color = Muted, fontSize = 10.sp)
                                    }
                                }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                    LAYOUT_THUMBNAIL -> {
                        items(items, key = { it.uri }) { item ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (item.uri in selectedUris) Accent.copy(alpha = .25f) else Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
                                    .combinedClickable(onClick = { itemClick(item) }, onLongClick = { itemLongClick(item) })
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                VideoThumbnail(uri = item.uri, isVideo = item.mime.startsWith("video/"), modifier = Modifier.size(96.dp, 54.dp).clip(RoundedCornerShape(8.dp)).combinedClickable(onClick = { thumbClick(item) }, onLongClick = { itemLongClick(item) }))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(item.name, color = AppTheme.colors.text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        if (isNewMedia(item, newLabelDays)) { Spacer(Modifier.width(4.dp)); NewBadge() }
                                    }
                                    Text(if (item.mime.startsWith("video/")) stringResource(R.string.main_video_duration, formatMediaDuration(item.duration)) else stringResource(R.string.main_audio), color = Muted, fontSize = 10.sp)
                                }
                            }
                            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
                        }
                    }
                    else -> {
                        items(items, key = { it.uri }) { item ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (item.uri in selectedUris) Accent.copy(alpha = .25f) else Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
                                    .combinedClickable(onClick = { itemClick(item) }, onLongClick = { itemLongClick(item) })
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.width(34.dp).combinedClickable(onClick = { thumbClick(item) }, onLongClick = { itemLongClick(item) }),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (item.mime.startsWith("audio/")) Icons.Outlined.MusicNote else Icons.Outlined.PlayCircle,
                                        contentDescription = item.name,
                                        tint = Accent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(item.name, color = AppTheme.colors.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        if (isNewMedia(item, newLabelDays)) { Spacer(Modifier.width(4.dp)); NewBadge() }
                                    }
                                    Text(if (item.mime.startsWith("audio/")) stringResource(R.string.main_audio) else stringResource(R.string.main_videos), color = Muted, fontSize = 10.sp)
                                }
                                Text(formatMediaDuration(item.duration), color = Muted, fontSize = 10.sp)
                            }
                            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
                        }
                    }
                }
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
                onClear = { selectedUris = emptySet() },
                propertiesItem = items.firstOrNull { it.uri == selectedUris.firstOrNull() }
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
            onLayoutMode = { value -> layoutMode = value; libraryPrefs.edit().putString("view_mode", value).apply() },
            onSortMode = { value ->
                if (value == sortMode) sortAscending = !sortAscending
                else { sortMode = value; sortAscending = defaultSortAscending(value) }
                libraryPrefs.edit().putString("sort_mode", sortMode).putBoolean("sort_ascending", sortAscending).apply()
            },
            onDismiss = { showViewOptions = false }
        )
    }
}

private fun updateMediaCategory(context: android.content.Context, uri: String, category: String, enabled: Boolean) {
    val prefs = context.getSharedPreferences("media_space_assignments", android.content.Context.MODE_PRIVATE)
    val categories = (prefs.getStringSet(uri, emptySet()) ?: emptySet()).toMutableSet()
    if (enabled) categories.add(category) else categories.remove(category)
    prefs.edit().putStringSet(uri, categories).apply()
}

private fun removeMediaCategory(context: android.content.Context, category: String) {
    val prefs = context.getSharedPreferences("media_space_assignments", android.content.Context.MODE_PRIVATE)
    val editor = prefs.edit()
    prefs.all.forEach { (key, value) ->
        val assigned = (value as? Set<*>)?.filterIsInstance<String>()?.toMutableSet() ?: return@forEach
        if (assigned.remove(category)) editor.putStringSet(key, assigned)
    }
    editor.apply()
}

// Round-2：分类改名时同步所有媒体的归属集合
private fun renameMediaCategory(context: android.content.Context, oldName: String, newName: String) {
    val prefs = context.getSharedPreferences("media_space_assignments", android.content.Context.MODE_PRIVATE)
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
private fun updatePlaybackName(context: android.content.Context, uri: String, newName: String) {
    val prefs = context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE)
    val editor = prefs.edit()
    if (prefs.getString("uri", null) == uri) editor.putString("name", newName)
    val array = runCatching { org.json.JSONArray(prefs.getString("items", "[]") ?: "[]") }.getOrDefault(org.json.JSONArray())
    var changed = false
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        if (obj.optString("uri") == uri) {
            obj.put("name", newName)
            changed = true
        }
    }
    if (changed) editor.putString("items", array.toString())
    editor.apply()
}

// 隐藏空间页：只显示 privateUris 里的媒体；点播、长按多选可移出或删除
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PrivateSpaceScreen(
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
                Text(stringResource(R.string.main_private_space), color = AppTheme.colors.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.main_private_total_media, media.size), color = Muted, fontSize = 11.sp)
            }
            Text(stringResource(R.string.main_change_pin), color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { showChangePin = true }.padding(8.dp))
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
                Text(stringResource(R.string.main_selected_count, selectedUris.size), color = AppTheme.colors.text, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
                Text(stringResource(R.string.main_move_out_private_space), color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onUnhide(selectedUris.toList()); selectedUris = emptySet() }.padding(8.dp))
                Text(stringResource(R.string.main_delete), color = Color(0xFFFF7777), fontSize = 13.sp, modifier = Modifier.clickable { requestDelete(selectedUris.toList()); selectedUris = emptySet() }.padding(8.dp))
                Text("✕", color = Muted, fontSize = 16.sp, modifier = Modifier.clickable { selectedUris = emptySet() }.padding(8.dp))
            }
        }
        if (media.isEmpty()) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.main_private_space_empty), color = AppTheme.colors.text, fontSize = 18.sp)
                Text(stringResource(R.string.main_private_space_empty_hint), color = Muted, fontSize = 12.sp)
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
        title = { Text(stringResource(R.string.main_move_to_category)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (categories.isEmpty()) Text(stringResource(R.string.main_no_custom_categories_hint), color = Muted)
                categories.forEach { category ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(category) }.padding(vertical = 12.dp)) {
                        Text(category, color = AppTheme.colors.text)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.main_cancel)) } },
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
        title = { Text(stringResource(R.string.main_rename)) },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.main_new_name)) }, singleLine = true)
        },
        confirmButton = { TextButton(onClick = { onConfirm(name.trim()) }) { Text(stringResource(R.string.main_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.main_cancel)) } },
        containerColor = Panel,
        titleContentColor = AppTheme.colors.text,
        textContentColor = Muted
    )
}

// Round-2：单个媒体的长按操作（首页继续播放卡片与播放记录用）：改名 / 删除 / 移入分类
@Composable
private fun MediaItemActionsDialog(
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
                Text(stringResource(R.string.main_media_actions), color = AppTheme.colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(item.name, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp, bottom = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { showRename = true }
                        .padding(vertical = 16.dp, horizontal = 4.dp)
                ) { Text(stringResource(R.string.main_rename_short), color = AppTheme.colors.text, fontSize = 15.sp) }
                HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { onDelete(); onDismiss() }
                        .padding(vertical = 16.dp, horizontal = 4.dp)
                ) { Text(stringResource(R.string.main_delete_file), color = Color(0xFFFF7777), fontSize = 15.sp) }
                HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { showMove = true }
                        .padding(vertical = 16.dp, horizontal = 4.dp)
                ) { Text(stringResource(R.string.main_move_to_category), color = AppTheme.colors.text, fontSize = 15.sp) }
                if (onHide != null) {
                    HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable { onHide(); onDismiss() }
                            .padding(vertical = 16.dp, horizontal = 4.dp)
                    ) { Text(stringResource(R.string.main_move_to_private_space), color = AppTheme.colors.text, fontSize = 15.sp) }
                }
                Text(
                    stringResource(R.string.main_cancel),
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
    onClear: () -> Unit,
    propertiesItem: LibraryMedia? = null
) {
    var showProperties by remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(R.string.main_selected_count, count), color = AppTheme.colors.text, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
        if (count == 1 && propertiesItem != null) Text(stringResource(R.string.main_properties), color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { showProperties = true }.padding(8.dp))
        if (count == 1) Text(stringResource(R.string.main_rename_short), color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onRename() }.padding(8.dp))
        Text(stringResource(R.string.main_move_to_category), color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onMove() }.padding(8.dp))
        if (onHide != null) Text(stringResource(R.string.main_hide), color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onHide() }.padding(8.dp))
        Text(stringResource(R.string.main_delete), color = Color(0xFFFF7777), fontSize = 13.sp, modifier = Modifier.clickable { onDelete() }.padding(8.dp))
        Text("✕", color = Muted, fontSize = 16.sp, modifier = Modifier.clickable { onClear() }.padding(8.dp))
    }
    if (showProperties && propertiesItem != null) {
        val item = propertiesItem
        val unknownLabel = stringResource(R.string.main_unknown)
        AlertDialog(onDismissRequest = { showProperties = false }, title = { Text(stringResource(R.string.main_media_properties)) },
            text = { Column {
                Text(stringResource(R.string.main_name_value, item.name), color = AppTheme.colors.text, fontSize = 13.sp)
                Text(stringResource(R.string.main_path_value, item.folder), color = Muted, fontSize = 12.sp)
                Text(stringResource(R.string.main_size_value, if (item.size > 0) String.format(java.util.Locale.US, "%.1f MB", item.size / 1048576.0) else unknownLabel), color = Muted, fontSize = 12.sp)
                Text(stringResource(R.string.main_duration_value, formatMediaDuration(item.duration)), color = Muted, fontSize = 12.sp)
                if (item.width > 0 && item.height > 0) Text(stringResource(R.string.main_resolution_value, item.width, item.height), color = Muted, fontSize = 12.sp)
                Text(stringResource(R.string.main_type_value, item.mime), color = Muted, fontSize = 12.sp)
                if (item.modified > 0) Text(stringResource(R.string.main_modified_time_value, java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(item.modified * 1000))), color = Muted, fontSize = 12.sp)
            } },
            confirmButton = { TextButton(onClick = { showProperties = false }) { Text(stringResource(R.string.main_close)) } },
            containerColor = Panel, titleContentColor = AppTheme.colors.text, textContentColor = Muted)
    }
}

private fun setLauncherIcon(context: android.content.Context, useLeaf: Boolean) {
    val pm = context.packageManager
    val vector = ComponentName(context, "com.example.myplayer.LauncherVector")
    val leaf = ComponentName(context, "com.example.myplayer.LauncherLeaf")
    pm.setComponentEnabledSetting(
        vector,
        if (useLeaf) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
        PackageManager.DONT_KILL_APP
    )
    pm.setComponentEnabledSetting(
        leaf,
        if (useLeaf) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP
    )
}

private fun isLeafLauncherIcon(context: android.content.Context): Boolean {
    val leaf = ComponentName(context, "com.example.myplayer.LauncherLeaf")
    return context.packageManager.getComponentEnabledSetting(leaf) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
}

private fun readMpvConf(context: android.content.Context): String =
    runCatching { java.io.File(context.filesDir, "mpv.conf").readText() }.getOrDefault("")

private fun readStringList(raw: String?): List<String> = runCatching {
    val array = org.json.JSONArray(raw ?: "[]")
    (0 until array.length()).mapNotNull { array.optString(it).takeIf { it.isNotBlank() } }
}.getOrDefault(emptyList())

private fun writeStringList(items: List<String>): String =
    org.json.JSONArray().apply { items.forEach { put(it) } }.toString()


@Composable
private fun NetworkScreen(modifier: Modifier = Modifier, onPlay: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("network_history", android.content.Context.MODE_PRIVATE) }
    var address by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(readStringList(prefs.getString("items", "[]"))) }
    fun isPlayable(value: String) = value.startsWith("http://") || value.startsWith("https://") || value.startsWith("ftp://")
    fun open(value: String) {
        val trimmed = value.trim()
        if (!isPlayable(trimmed)) {
            error = context.getString(R.string.main_url_must_start_with)
            return
        }
        error = null
        history = listOf(trimmed) + history.filterNot { it == trimmed }
        prefs.edit().putString("items", writeStringList(history)).apply()
        onPlay(trimmed)
    }
    Column(modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text(stringResource(R.string.main_network_playback), color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.main_network_playback_hint), color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(22.dp))
        OutlinedTextField(
            value = address,
            onValueChange = { address = it; error = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.main_network_address_label)) },
            placeholder = { Text("https://example.com/video.mp4") },
            singleLine = true
        )
        error?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(message, color = Color(0xFFFF8888), fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = { open(address) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.main_open_and_play)) }
        Spacer(Modifier.height(26.dp))
        Text(stringResource(R.string.main_recently_used), color = AppTheme.colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        if (history.isEmpty()) {
            Text(stringResource(R.string.main_no_network_history), color = Muted, fontSize = 12.sp)
        } else {
            history.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(10.dp))
                        .clickable { open(item) }.padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(item, color = AppTheme.colors.text, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("×", color = Muted, fontSize = 20.sp, modifier = Modifier.clickable { history = history.filterNot { it == item }; prefs.edit().putString("items", writeStringList(history)).apply() }.padding(6.dp))
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

private fun formatMediaDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%02d:%02d:%02d".format(java.util.Locale.US, hours, minutes, seconds)
    else "%02d:%02d".format(java.util.Locale.US, minutes, seconds)
}

@Composable
private fun SettingsSection(modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    Column(modifier.fillMaxSize().background(Bg).padding(20.dp)) {
        Text(stringResource(R.string.main_playback_settings), color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.main_playback_settings_hint), color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(22.dp))
        listOf(Triple(SETTING_LIST, R.string.main_list, R.string.main_list_settings_subtitle), Triple(SETTING_LAUNCHER_ICON, R.string.main_launcher_icon, R.string.main_launcher_icon_subtitle), Triple(SETTING_THEME, R.string.main_theme, R.string.main_theme_subtitle), Triple(SETTING_LANGUAGE, R.string.main_language, R.string.main_language_subtitle)).forEach { item ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(14.dp))
                    .clickable { onSelect(item.first) }.padding(17.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(item.second), color = AppTheme.colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(item.third), color = Muted, fontSize = 11.sp)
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
private fun ListSettingsPage(modifier: Modifier = Modifier, onBack: () -> Unit, onOpenFolders: () -> Unit, onOpenSubtitleFolders: () -> Unit = {}, onRescan: () -> Unit = {}) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("list_settings", android.content.Context.MODE_PRIVATE) }
    val subtitlePrefs = remember { context.getSharedPreferences("subtitle_folders", android.content.Context.MODE_PRIVATE) }
    var subtitleFolderCount by remember { mutableStateOf(subtitlePrefs.getStringSet("folders", emptySet())?.size ?: 0) }
    var autoLoadSubtitle by remember { mutableStateOf(subtitlePrefs.getBoolean("auto_load", true)) }
    var scrollToLast by remember { mutableStateOf(prefs.getBoolean("scroll_to_last_played", false)) }
    var thumbnailSelect by remember { mutableStateOf(prefs.getBoolean("thumbnail_select", false)) }
    var showHistory by remember { mutableStateOf(prefs.getBoolean("show_local_history", true)) }
    var newDays by remember { mutableIntStateOf(prefs.getInt("new_label_days", 0)) }
    var respectNomedia by remember { mutableStateOf(prefs.getBoolean("respect_nomedia", true)) }
    var showNewDialog by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = AppTheme.colors.text, fontSize = 24.sp, modifier = Modifier.clickable { onBack() }.padding(end = 16.dp))
            Text(stringResource(R.string.main_list), color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(22.dp))
        Text(stringResource(R.string.main_appearance), color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        ListToggleRow(stringResource(R.string.main_scroll_to_last_played), stringResource(R.string.main_scroll_to_last_played_hint), scrollToLast) { scrollToLast = it; prefs.edit().putBoolean("scroll_to_last_played", it).apply() }
        ListToggleRow(stringResource(R.string.main_select_thumbnail), stringResource(R.string.main_select_thumbnail_hint), thumbnailSelect) { thumbnailSelect = it; prefs.edit().putBoolean("thumbnail_select", it).apply() }
        ListToggleRow("Show local playback history", "Display recent local playback history on the home page.", showHistory) { showHistory = it; prefs.edit().putBoolean("show_local_history", it).apply() }
        ListValueRow(stringResource(R.string.main_new_label_duration), stringResource(R.string.main_new_label_duration_hint), if (newDays == 0) stringResource(R.string.main_off) else stringResource(R.string.main_days_count, newDays)) { showNewDialog = true }
        Spacer(Modifier.height(22.dp))
        Text(stringResource(R.string.main_scan), color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        ListValueRow(stringResource(R.string.main_folders), stringResource(R.string.main_choose_library_folders), "") { onOpenFolders() }
        val allFilesGranted = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
        ListValueRow(stringResource(R.string.main_all_files_access), stringResource(R.string.main_all_files_access_hint), if (allFilesGranted) stringResource(R.string.main_granted) else stringResource(R.string.main_not_granted)) {
            runCatching {
                context.startActivity(
                    android.content.Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:${context.packageName}")
                    )
                )
            }
        }
        ListToggleRow(stringResource(R.string.main_respect_nomedia), stringResource(R.string.main_respect_nomedia_hint), respectNomedia) { respectNomedia = it; prefs.edit().putBoolean("respect_nomedia", it).apply(); onRescan() }
        Spacer(Modifier.height(22.dp))
        Text(stringResource(R.string.main_subtitles), color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        ListValueRow(stringResource(R.string.main_subtitle_folders), stringResource(R.string.main_subtitle_folders_hint), if (subtitleFolderCount == 0) stringResource(R.string.main_not_set) else stringResource(R.string.main_folder_count_value, subtitleFolderCount)) { onOpenSubtitleFolders() }
        ListToggleRow(stringResource(R.string.main_auto_load_same_name_subtitle), stringResource(R.string.main_auto_load_same_name_subtitle_hint), autoLoadSubtitle) { autoLoadSubtitle = it; subtitlePrefs.edit().putBoolean("auto_load", it).apply() }
    }
    if (showNewDialog) {
        AlertDialog(onDismissRequest = { showNewDialog = false }, title = { Text(stringResource(R.string.main_new_label_duration)) },
            text = {
                Column {
                    listOf(stringResource(R.string.main_off) to 0, stringResource(R.string.main_days_1) to 1, stringResource(R.string.main_days_3) to 3, stringResource(R.string.main_days_7) to 7, stringResource(R.string.main_days_30) to 30).forEach { (label, days) ->
                        Row(Modifier.fillMaxWidth().clickable { newDays = days; prefs.edit().putInt("new_label_days", days).apply(); showNewDialog = false }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = newDays == days, onClick = { newDays = days; prefs.edit().putInt("new_label_days", days).apply(); showNewDialog = false })
                            Spacer(Modifier.width(8.dp))
                            Text(label, color = AppTheme.colors.text)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showNewDialog = false }) { Text(stringResource(R.string.main_done)) } },
            containerColor = Panel, titleContentColor = AppTheme.colors.text, textContentColor = Muted)
    }
}

// 文件夹显隐：勾选批量操作；隐藏切换显隐；移除从列表删掉（可重新添加）
@Composable
private fun FolderPickerPage(
    modifier: Modifier = Modifier,
    folders: List<String>,
    hiddenFolders: Set<String>,
    onBack: () -> Unit,
    onToggleHidden: (Set<String>) -> Unit,
    onRemove: (Set<String>) -> Unit,
    onAdd: () -> Unit,
    onRefresh: () -> Unit,
    excludeMusic: Boolean = false,
    onExcludeMusicChange: (Boolean) -> Unit = {}
) {
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    Column(modifier.fillMaxSize().background(Bg).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = AppTheme.colors.text, fontSize = 24.sp, modifier = Modifier.clickable { onBack() }.padding(end = 16.dp))
            Text(stringResource(R.string.main_folders), color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("⟳", color = Accent, fontSize = 22.sp, modifier = Modifier.clickable { onRefresh() }.padding(8.dp))
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().clickable { onExcludeMusicChange(!excludeMusic) }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = excludeMusic, onCheckedChange = { onExcludeMusicChange(it) }, colors = CheckboxDefaults.colors(checkedColor = Accent, uncheckedColor = Muted))
            Spacer(Modifier.width(8.dp))
            Column {
                Text(stringResource(R.string.main_exclude_music), color = AppTheme.colors.text, fontSize = 15.sp)
                Text(stringResource(R.string.main_exclude_music_hint), color = Muted, fontSize = 12.sp)
            }
        }
        HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
        Spacer(Modifier.height(8.dp))
        if (folders.isEmpty()) {
            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.main_no_folders_yet), color = AppTheme.colors.text, fontSize = 18.sp)
                Text(stringResource(R.string.main_no_folders_hint), color = Muted, fontSize = 12.sp)
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(folders, key = { it }) { folder ->
                    val hidden = folder in hiddenFolders
                    Row(
                        Modifier.fillMaxWidth().clickable { if (hidden) onToggleHidden(setOf(folder)) else selected = if (folder in selected) selected - folder else selected + folder }.padding(vertical = 12.dp),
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
            Text(stringResource(R.string.main_add), color = Accent, fontSize = 15.sp, modifier = Modifier.clickable { onAdd() }.padding(10.dp))
            Text(stringResource(R.string.main_hide_restore), color = if (selected.isEmpty()) Muted else Accent, fontSize = 15.sp, modifier = Modifier.clickable(enabled = selected.isNotEmpty()) { onToggleHidden(selected); selected = emptySet() }.padding(10.dp))
            Text(stringResource(R.string.main_remove), color = if (selected.isEmpty()) Muted else Accent, fontSize = 15.sp, modifier = Modifier.clickable(enabled = selected.isNotEmpty()) { onRemove(selected); selected = emptySet() }.padding(10.dp))
        }
    }
}

// 字幕文件夹：添加后播放器内选字幕与同名自动加载都从这里找；每个文件夹只需授权一次
@Composable
private fun SubtitleFoldersPage(modifier: Modifier = Modifier, onBack: () -> Unit) {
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
            Text(stringResource(R.string.main_subtitle_folders), color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.main_subtitle_folders_page_hint), color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
        if (message.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(message, color = Color(0xFFFF8A80), fontSize = 12.sp)
        }
        Spacer(Modifier.height(16.dp))
        if (folders.isEmpty()) {
            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.main_no_subtitle_folders), color = AppTheme.colors.text, fontSize = 18.sp)
                Text(stringResource(R.string.main_no_subtitle_folders_hint), color = Muted, fontSize = 12.sp)
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(folders, key = { it }) { uriStr ->
                    val label = subtitleFolderLabel(android.net.Uri.parse(uriStr))
                    val ok = uriStr in granted
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(label, color = AppTheme.colors.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!ok) Text(stringResource(R.string.main_permission_expired_hint), color = Color(0xFFFF8A80), fontSize = 11.sp)
                        }
                        Text(stringResource(R.string.main_remove), color = Accent, fontSize = 14.sp, modifier = Modifier.clickable {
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
            Text(stringResource(R.string.main_add), color = Accent, fontSize = 15.sp, modifier = Modifier.clickable { subtitleFolderPicker.launch(null) }.padding(10.dp))
        }
    }
}

// 列表设置 → 识别 .nomedia：文件夹本身或任一上级文件夹里有 .nomedia 文件即排除
private fun folderHasNomedia(folder: String): Boolean {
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
    return if (folder == DEVICE_MEDIA_FOLDER || folder.isBlank()) root else "$root/$folder"
}

// 字幕文件夹（设置 > 列表 > 字幕文件夹）：播放器内选字幕与同名自动加载都从这里找；
// 存的是 SAF 文件夹授权的 tree URI（PlayerScreen 也读同一份偏好），文件夹本身不挪地方
private const val SUBTITLE_FOLDERS_PREFS = "subtitle_folders"

fun readSubtitleFolderUris(context: android.content.Context): List<String> {
    return context.getSharedPreferences(SUBTITLE_FOLDERS_PREFS, android.content.Context.MODE_PRIVATE)
        .getStringSet("folders", emptySet())?.toList()?.sorted() ?: emptyList()
}

fun readSubtitleAutoLoad(context: android.content.Context): Boolean {
    return context.getSharedPreferences(SUBTITLE_FOLDERS_PREFS, android.content.Context.MODE_PRIVATE)
        .getBoolean("auto_load", true)
}

// 添加一个字幕文件夹：只认内置存储的子文件夹；返回 null 表示成功，否则返回要显示的错误
fun addSubtitleFolder(context: android.content.Context, treeUri: android.net.Uri): String? {
    val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return context.getString(R.string.main_cannot_read_folder)
    if (!docId.startsWith("primary:")) return context.getString(R.string.main_internal_storage_only)
    val relative = docId.removePrefix("primary:").trimEnd('/')
    if (relative.isEmpty()) return context.getString(R.string.main_pick_subfolder)
    runCatching { context.contentResolver.takePersistableUriPermission(treeUri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }.onFailure { return context.getString(R.string.main_permission_save_failed) }
    val prefs = context.getSharedPreferences(SUBTITLE_FOLDERS_PREFS, android.content.Context.MODE_PRIVATE)
    val set = prefs.getStringSet("folders", emptySet())?.toMutableSet() ?: mutableSetOf()
    set += treeUri.toString()
    prefs.edit().putStringSet("folders", set).apply()
    return null
}

fun removeSubtitleFolders(context: android.content.Context, uris: Set<String>) {
    val prefs = context.getSharedPreferences(SUBTITLE_FOLDERS_PREFS, android.content.Context.MODE_PRIVATE)
    val set = prefs.getStringSet("folders", emptySet())?.toMutableSet() ?: mutableSetOf()
    set -= uris
    prefs.edit().putStringSet("folders", set).apply()
    uris.forEach { uriStr ->
        runCatching {
            context.contentResolver.releasePersistableUriPermission(android.net.Uri.parse(uriStr), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

// 字幕文件夹在列表里显示的相对路径（tree URI 里取 primary: 后面的部分）
fun subtitleFolderLabel(treeUri: android.net.Uri): String {
    val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return treeUri.toString()
    return docId.removePrefix("primary:").trimEnd('/').ifBlank { "/" }
}

// “NEW”标签：文件修改时间在设定天数以内（0 = 关闭）
private fun isNewMedia(item: LibraryMedia, days: Int): Boolean {
    if (days <= 0 || item.modified <= 0L) return false
    val nowSec = System.currentTimeMillis() / 1000
    return nowSec - item.modified < days * 86400L
}