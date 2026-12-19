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

private const val CONTENT_ALL_FOLDERS = "全部文件夹"
private const val CONTENT_FILES = "文件"
private const val CONTENT_FOLDERS = "文件夹"
private const val LAYOUT_LIST = "列表"
private const val LAYOUT_GRID = "网格"
private const val LAYOUT_THUMBNAIL = "缩略图"
private const val SORT_TITLE = "标题"
private const val SORT_DATE = "日期"
private const val SORT_LENGTH = "长度"

/** 排序默认方向：标题默认 A→Z（正序），日期默认最新在前，长度默认最长在前。 */
private fun defaultSortAscending(mode: String): Boolean = mode == SORT_TITLE

// Round-2：按文件名与时长自动分类（海报、文件页筛选、分类直达页共用）
private val EPISODE_PATTERN = Regex("(?i)(S\\d{1,2}E\\d{1,2}|\\bE\\d{1,3}\\b|第\\s*\\d+\\s*集|全\\s*\\d+\\s*集)")
private const val MOVIE_MIN_DURATION_MS = 4_200_000L // 70 分钟
private fun classifyMedia(item: LibraryMedia): String {
    if (!item.mime.startsWith("video/")) return "其他"
    if (EPISODE_PATTERN.containsMatchIn(item.name)) return "电视剧"
    return if (item.duration >= MOVIE_MIN_DURATION_MS) "电影" else "电视剧"
}

@RequiresApi(29)
private fun recoverableSecurityIntentSender(error: Exception): android.content.IntentSender? {
    val recoverable = error as? android.app.RecoverableSecurityException ?: return null
    return recoverable.userAction.actionIntent.intentSender
}

class MainActivity : ComponentActivity() {
    var playerActive by mutableStateOf(false)
    var pipMode by mutableStateOf(false)
    // 后台播放开着时按 Home 不进画中画，只让音频在后台继续
    var backgroundAudioActive by mutableStateOf(false)
    var pendingPlayUri by mutableStateOf<String?>(null)
    var pipAspectRatio by mutableStateOf(android.util.Rational(16, 9))
    var pipPlaying by mutableStateOf(true)
    var pipSourceRectHint: android.graphics.Rect? = null
    // 提示框捕获时的画面比例；切视频后形状不匹配的旧提示框不再下发，
    // 避免部分 ROM（MIUI 等）按 hint 形状定窗、压过 setAspectRatio
    var pipSourceRectHintAspect: Float = 0f
    // 上次“成功下发”的小窗参数（比例、播放态、是否带提示框）。
    // 下发被丢弃/异常吞掉时记录不更新，下一次 refreshPipParams 自动重试，保证最终收敛
    private var lastPushedPipKey: Triple<android.util.Rational, Boolean, Boolean>? = null

    private fun hintMatchesAspect(): Boolean {
        val hintAspect = pipSourceRectHintAspect
        if (hintAspect <= 0f) return true
        val ratio = pipAspectRatio.numerator.toFloat() / pipAspectRatio.denominator
        return kotlin.math.abs(hintAspect - ratio) <= 0.02f * hintAspect
    }

    // 进入小窗/下发参数共用：只返回形状仍匹配当前比例的提示框
    fun usablePipSourceRectHint(): android.graphics.Rect? =
        pipSourceRectHint?.takeIf { !it.isEmpty && hintMatchesAspect() }

    fun updatePipAspect(ratio: android.util.Rational) {
        val rawAspect = ratio.numerator.toFloat() / ratio.denominator
        if (!rawAspect.isFinite() || rawAspect <= 0f) return
        // PiP 系统比例范围 0.42..2.39，超出钳到边界不丢弃
        val aspect = rawAspect.coerceIn(0.42f, 2.39f)
        val width = 1000
        val height = (width / aspect).toInt().coerceIn(420, 2380)
        val newRatio = android.util.Rational(width, height)
        val changed = newRatio != pipAspectRatio
        pipAspectRatio = newRatio
        refreshPipParams()
        // 比例真变化且小窗正在显示时，核对系统是否照做（部分 ROM 忽略换向等更新）
        if (changed && pipMode) schedulePipShapeCheck()
    }

    // PiP 小窗按钮刷新：播放/暂停图标随状态变；进 PiP、切歌/暂停、画面比例变时都调
    fun refreshPipParams() {
        if (pipMode && android.os.Build.VERSION.SDK_INT >= 26) {
            val hint = usablePipSourceRectHint()
            val key = Triple(pipAspectRatio, pipPlaying, hint != null)
            // 参数已一致就不重复下发：同值重发会引发布局抖动
            if (key == lastPushedPipKey) return
            runCatching { setPictureInPictureParams(buildPipParams(this, pipAspectRatio, pipPlaying, hint)) }
                .onSuccess { lastPushedPipKey = key }
        }
    }

    // —— 小窗形状兜底 ——
    // 普通 setAspectRatio 允许在小窗显示期间更新，但部分 ROM/版本会忽略
    // （横竖互换的更新尤甚）。发出更新后延时核对窗口实际宽高比；
    // 若系统没照做，就退小窗并立即重进——进入小窗时的宽高比系统必然接受。
    // 代价：被忽略的场景会出现一次“回全屏再缩回”的转场。
    private var pipShapeCheckPending = false
    private var pendingPipReenter = false

    private fun schedulePipShapeCheck() {
        if (pipShapeCheckPending) return
        pipShapeCheckPending = true
        window.decorView.postDelayed({
            pipShapeCheckPending = false
            if (!pipMode || isFinishing || !playerActive) return@postDelayed
            val w = window.decorView.width
            val h = window.decorView.height
            if (w <= 0 || h <= 0) return@postDelayed
            val want = pipAspectRatio.numerator.toFloat() / pipAspectRatio.denominator
            val got = w.toFloat() / h
            if (kotlin.math.abs(got - want) > 0.09f * want) {
                pendingPipReenter = true
                // Activity 没有 exitPictureInPictureMode() 公共 API（android-35 已核实不存在）：
                // 把自己的任务带回前台，小窗即放大回全屏、退出 PiP
                runCatching {
                    startActivity(android.content.Intent(this, MainActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                }
            }
        }, 700)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (playerActive && !backgroundAudioActive && android.os.Build.VERSION.SDK_INT >= 26) {
            enterPictureInPictureMode(buildPipParams(this, pipAspectRatio, pipPlaying, usablePipSourceRectHint()))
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
        if (isInPictureInPictureMode) {
            // 进入小窗强制下发一次当前参数（清去重记录），保证窗形/按钮立即与状态一致
            lastPushedPipKey = null
            refreshPipParams()
        } else if (pendingPipReenter) {
            // 形状兜底：刚为重建窗形退出小窗，紧接着按新比例重进
            pendingPipReenter = false
            window.decorView.postDelayed({
                if (playerActive && !isFinishing && android.os.Build.VERSION.SDK_INT >= 26) {
                    runCatching { enterPictureInPictureMode(buildPipParams(this, pipAspectRatio, pipPlaying, usablePipSourceRectHint())) }
                }
            }, 150)
        }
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
    var selectedTab by remember { mutableStateOf("首页") }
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
    var requestedMediaFilter by remember { mutableStateOf("全部") }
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
    var scanMessage by remember { mutableStateOf("媒体库尚未扫描") }
    var scanning by remember { mutableStateOf(false) }
    val mediaPermissions = remember {
        if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    fun refreshLibrary() {
        if (scanning) return
        scope.launch {
                        scanning = true
            scanMessage = "正在扫描媒体库…"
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
            scanMessage = "已扫描 ${library.size} 个媒体文件"
            } finally {
                scanning = false
            }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) refreshLibrary()
        else scanMessage = "未获得媒体读取权限"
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
                fileOpMessage = "删除已完成"
                refreshLibrary()
            }
        } else {
            fileOpMessage = "系统未授权删除" + if (pendingAuthDeletes.isNotEmpty()) "，还有 ${pendingAuthDeletes.size} 个文件未处理" else ""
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
            fileOpMessage = "没有可删除的文件"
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
                    fileOpMessage = if (deletedUris.isNotEmpty()) "删除已完成" else "没有删除任何文件"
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
                fileOpMessage = if (deletedUris.isNotEmpty()) "删除已完成" else "没有删除任何文件"
                refreshLibrary()
            }
        } catch (e: Exception) {
            fileOpMessage = "无法删除：${e.localizedMessage ?: e.javaClass.simpleName}"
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
                fileOpMessage = "改名失败：${e.localizedMessage ?: e.javaClass.simpleName}"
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
            fileOpMessage = "已改名为 $finalName"
            refreshLibrary()
        }
    }
    val renameLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val pending = pendingRename
        pendingRename = null
        if (result.resultCode == android.app.Activity.RESULT_OK && pending != null) {
            if (doRenameUpdate(pending.first, pending.second)) {
                updatePlaybackName(context, pending.first.uri, pending.second)
                fileOpMessage = "已改名为 ${pending.second}"
                refreshLibrary()
            }
        } else if (pending != null) {
            fileOpMessage = "未授权改名"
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
            if (!updated) lastRenameError = "媒体库没有更新任何行"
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
        val sourcePath = queryDataPath(item.uri) ?: run { lastRenameError = "找不到文件路径"; return null }
        val source = java.io.File(sourcePath)
        if (!source.exists()) { lastRenameError = "文件不存在"; return null }
        val dir = java.io.File(volumeRootOf(sourcePath), "MyPlayer/.PRIVATE")
        if (!dir.exists() && !dir.mkdirs()) { lastRenameError = "无法创建隐藏目录"; return null }
        runCatching { java.io.File(dir, ".nomedia").createNewFile() }
        var target = java.io.File(dir, item.name + HIDE_SUFFIX)
        var suffix = 1
        while (target.exists()) {
            target = java.io.File(dir, item.name + "." + suffix + HIDE_SUFFIX)
            suffix++
        }
        val moved = runCatching { source.renameTo(target) }.getOrDefault(false)
        if (!moved) { lastRenameError = "移动文件失败"; return null }
        scanPaths(sourcePath, target.absolutePath)
        return item.copy(uri = android.net.Uri.fromFile(target).toString())
    }
    fun unhideByFile(record: LibraryMedia): Boolean {
        val hiddenPath = android.net.Uri.parse(record.uri).path ?: return false
        val source = java.io.File(hiddenPath)
        if (!source.exists()) { lastRenameError = "隐藏文件不存在"; return false }
        val folder = record.folder.takeIf { it.isNotBlank() && it != "设备媒体" } ?: "Download"
        val dir = if (folder.startsWith("/storage/")) java.io.File(folder) else java.io.File(volumeRootOf(hiddenPath), folder)
        if (!dir.exists() && !dir.mkdirs()) { lastRenameError = "无法创建原目录"; return false }
        var target = java.io.File(dir, record.name)
        var suffix = 1
        while (target.exists()) {
            val base = record.name.substringBeforeLast('.', record.name)
            val ext = record.name.substringAfterLast('.', "")
            target = java.io.File(dir, if (ext.isBlank()) "$base ($suffix)" else "$base ($suffix).$ext")
            suffix++
        }
        val moved = runCatching { source.renameTo(target) }.getOrDefault(false)
        if (!moved) { lastRenameError = "移回文件失败"; return false }
        scanPaths(hiddenPath, target.absolutePath)
        return true
    }
    fun applyUnhide(items: List<LibraryMedia>) {
        val succeeded = items.filter { item -> renameDisplayName(item.uri, item.name, item.mime, item.folder.takeIf { it.isNotBlank() && it != "设备媒体" } ?: "Download") }
        if (succeeded.isNotEmpty()) {
            privateRecords = privateRecords.filter { record -> succeeded.none { it.uri == record.uri } }
            writePrivateRecords(privatePrefs, privateRecords)
            setPrivate(succeeded.map { it.uri }, false)
        }
        val failed = items.size - succeeded.size
        fileOpMessage = when {
            failed == 0 -> "已移出隐藏空间 ${succeeded.size} 个文件"
            succeeded.isEmpty() -> "移出失败：$lastRenameError，文件仍在隐藏空间"
            else -> "已移出 ${succeeded.size} 个，$failed 个失败：$lastRenameError"
        }
        refreshLibrary()
    }
    val unhideLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val pending = pendingUnhide
        pendingUnhide = emptyList()
        if (result.resultCode == android.app.Activity.RESULT_OK && pending.isNotEmpty()) applyUnhide(pending)
        else if (pending.isNotEmpty()) fileOpMessage = "未授权改名，文件仍在隐藏空间"
    }
    fun requestHide(uris: List<String>) {
        val items = allLibrary.filter { it.uri in uris }
        if (items.isEmpty()) return
        if (!hasAllFilesAccess()) {
            fileOpMessage = "隐藏需要“所有文件访问”授权，已为你打开系统设置，授权后回来再隐藏一次"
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
            failedCount == 0 -> "已隐藏 ${records.size} 个文件，移到 MyPlayer/.PRIVATE 并改名，媒体库和相册里也看不到了"
            records.isEmpty() -> "隐藏失败：$lastRenameError"
            else -> "已隐藏 ${records.size} 个，$failedCount 个失败：$lastRenameError"
        }
        refreshLibrary()
    }
    fun requestUnhide(uris: List<String>) {
        val allRecords = privateRecords.filter { it.uri in uris }
        val fileRecords = allRecords.filter { it.uri.startsWith("file://") }
        if (fileRecords.isNotEmpty()) {
            if (!hasAllFilesAccess()) {
                fileOpMessage = "移出需要“所有文件访问”授权，已为你打开系统设置，授权后回来再试"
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
                failedCount == 0 -> "已移出隐藏空间 ${succeeded.size} 个文件，搬回原目录"
                succeeded.isEmpty() -> "移出失败：$lastRenameError，文件仍在隐藏空间"
                else -> "已移出 ${succeeded.size} 个，$failedCount 个失败：$lastRenameError"
            }
            refreshLibrary()
            return
        }
        val records = allRecords
        val legacy = uris.filter { uri -> records.none { it.uri == uri } }
        if (legacy.isNotEmpty()) setPrivate(legacy, false)
        if (records.isEmpty()) {
            if (legacy.isNotEmpty()) fileOpMessage = "已移出隐藏空间 ${legacy.size} 个文件"
            return
        }
        val direct = records.filter { renameDisplayName(it.uri, it.name, it.mime, it.folder.takeIf { folder -> folder.isNotBlank() && folder != "设备媒体" } ?: "Download") }
        val needAuth = records - direct.toSet()
        if (direct.isNotEmpty()) {
            privateRecords = privateRecords.filter { record -> direct.none { it.uri == record.uri } }
            writePrivateRecords(privatePrefs, privateRecords)
            setPrivate(direct.map { it.uri }, false)
        }
        if (needAuth.isEmpty()) {
            fileOpMessage = "已移出隐藏空间 ${direct.size + legacy.size} 个文件"
            refreshLibrary()
        } else if (android.os.Build.VERSION.SDK_INT >= 30) {
            pendingUnhide = needAuth
            val request = MediaStore.createWriteRequest(context.contentResolver, needAuth.map { android.net.Uri.parse(it.uri) })
            unhideLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
        } else {
            fileOpMessage = "移出失败：系统未授权改名，文件仍在隐藏空间"
            refreshLibrary()
        }
    }
    // 忘记 PIN 重置：先把隐藏的文件全部移回正常列表（改名的改回原名）。
    // S-03：全部移出成功才清 PIN——顺序反了会在无"所有文件访问"授权时留下
    // "无锁隐藏空间"中间态（PIN 已清、文件还在隐藏）。
    fun resetPrivatePin() {
        val hiddenNow = privateUris.size
        requestUnhide(privateUris.toList())
        if (privateUris.isEmpty()) {
            writePinHash(context, null)
            fileOpMessage = if (hiddenNow == 0) "已重置 PIN" else "已重置 PIN，并把 $hiddenNow 个文件移回正常列表"
        } else {
            fileOpMessage = "有文件仍在隐藏空间（可能需要先授予“所有文件访问”权限），PIN 未清除；把文件全部移出后可再次重置"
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
        if (setting == "高级设置") {
            mpvConfDraft = readMpvConf(context)
            showMpvConfEditor = true
        } else if (setting == "启动器图标") {
            showLauncherIconDialog = true
        } else if (setting == "列表") {
            settingsPage = "list"
        } else if (setting == "帮助文档") {
            // 帮助文档页挂在“设置”标签下，首页“专业播放”点进来要先切过去
            settingsPage = "helpdoc"
            selectedTab = "设置"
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
                fileOpMessage = "暂只支持内置存储文件夹"
                return@let
            }
            val relative = docId.removePrefix("primary:").trimEnd('/')
            if (relative.isEmpty()) {
                fileOpMessage = "请选择一个子文件夹"
                return@let
            }
            addFolder(relative)
        }
    }
    // 返回键：不在首页时先回首页（设置里的列表/文件夹页也直接回首页），在首页再按才退出
    BackHandler(enabled = currentUri == null && selectedTab != "首页") {
        selectedTab = "首页"
        settingsPage = "main"
    }

    if (currentUri != null) {
        PlayerScreen(uri = currentUri!!, onBack = { currentUri = null; resumePositionMs = 0L }, queue = currentQueue ?: sortMediaItems(library.filter { it.mime.startsWith("video/") }, libraryPrefs.getString("sort_mode", SORT_TITLE) ?: SORT_TITLE, libraryPrefs.getBoolean("sort_ascending", true)).map { it.uri }, onSelectMedia = { playUri(it, 0L, currentQueue) }, resumePositionMs = resumePositionMs, onVideoAspectChanged = { (context as? MainActivity)?.updatePipAspect(it) }, onBackgroundAudioChanged = { enabled -> (context as? MainActivity)?.let { act -> act.backgroundAudioActive = enabled } }, onPlayingChanged = { playing -> (context as? MainActivity)?.let { act -> act.pipPlaying = playing; act.refreshPipParams() } }, pipAspectRatio = activity?.pipAspectRatio ?: android.util.Rational(16, 9), initialAspect = (allLibrary.firstOrNull { it.uri == currentUri } ?: library.firstOrNull { it.uri == currentUri })?.let { if (it.width > 0 && it.height > 0) it.width.toFloat() / it.height else 0f } ?: 0f)
    } else {
        Scaffold(
            containerColor = Bg,
            bottomBar = {
                NavigationBar(
                    containerColor = Panel,
                    contentColor = AppTheme.colors.text
                ) {
                    listOf("首页", "文件", "网络", "设置").forEach { tab ->
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab; if (tab != "设置") settingsPage = "main" },
                            icon = {
                                Icon(
                                    imageVector = when (tab) {
                                        "首页" -> Icons.Outlined.Home
                                        "文件" -> Icons.Outlined.Folder
                                        "网络" -> Icons.Outlined.Public
                                        else -> Icons.Outlined.Settings
                                    },
                                    contentDescription = tab,
                                    modifier = Modifier.size(24.dp)
                                )
                            },
                            label = { Text(tab) },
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
                "首页" -> HomeScreen(
                    modifier = Modifier.padding(padding),
                    onOpenUrl = { showUrlDialog = true },
                    onOpenLocal = { selectedTab = "文件"; openVideoPicker() },
                    onOpenCategory = { requestedMediaFilter = it; selectedTab = "空间" },
                    onPlayHistory = { uri, positionMs -> playUri(uri, positionMs) },
                    onOpenSetting = openSetting,
                    library = library,
                    privateUris = privateUris,
                    privateNames = privateRecords.map { it.name }.toSet(),
                    onOpenPrivateSpace = { selectedTab = "隐藏空间" },
                    onResetPrivatePin = { resetPrivatePin() },
                    onHideMedia = { requestHide(it) },
                    requestDelete = { requestDelete(it) },
                    requestRename = { item, name -> requestRename(item, name) }
                )
                "空间" -> CategoryScreen(
                    modifier = Modifier.padding(padding), media = library, filter = requestedMediaFilter,
                    onPlay = { playUri(it) }, onScan = { if (mediaPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) refreshLibrary() else permissionLauncher.launch(mediaPermissions) },
                    requestDelete = { requestDelete(it) }, requestRename = { item, name -> requestRename(item, name) },
                    onHideMedia = { requestHide(it) }
                )
                "隐藏空间" -> PrivateSpaceScreen(
                    modifier = Modifier.padding(padding), media = privateMedia,
                    onPlay = { playUri(it, 0L, privateMedia.filter { item -> item.mime.startsWith("video/") }.map { it.uri }) },
                    onUnhide = { requestUnhide(it) },
                    requestDelete = { requestDelete(it) }
                )
                "文件" -> FileSection(
                    modifier = Modifier.padding(padding), media = library, status = scanMessage,
                    onScan = { if (mediaPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) refreshLibrary() else permissionLauncher.launch(mediaPermissions) },
                    onPick = openVideoPicker, onPlay = { playUri(it) }, initialFilter = "全部",
                    requestDelete = { requestDelete(it) }, requestRename = { item, name -> requestRename(item, name) },
                    onHideMedia = { requestHide(it) },
                    hiddenFolders = hiddenFolders, onExcludeFolder = { folder -> setFolderHidden(folder, true) }
                )
                "网络" -> NetworkScreen(
                    modifier = Modifier.padding(padding),
                    onPlay = { playUri(it) }
                )
                "设置" -> when (settingsPage) {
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
                    onOpenLocal = { selectedTab = "文件"; openVideoPicker() },
                    onOpenCategory = { requestedMediaFilter = it; selectedTab = "空间" },
                    onPlayHistory = { uri, positionMs -> playUri(uri, positionMs) },
                    onOpenSetting = openSetting,
                    library = library,
                    privateUris = privateUris,
                    privateNames = privateRecords.map { it.name }.toSet(),
                    onOpenPrivateSpace = { selectedTab = "隐藏空间" },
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
            "解码方式" -> listOf("自动" to "auto-safe", "硬件解码" to "mediacodec-copy", "软件解码" to "no")
            "字幕设置" -> listOf("较小" to "0.8", "标准" to "1.0", "较大" to "1.3", "特大" to "1.6")
            "播放速度" -> emptyList()
            "默认播放方向" -> listOf("自动" to "auto", "横屏" to "landscape", "竖屏" to "portrait")
            "主题" -> listOf("深色" to THEME_DARK, "浅色线条" to THEME_LIGHT)
            else -> listOf("自动画面比例" to "no", "强制 16:9" to "16:9", "强制 4:3" to "4:3")
        }
        val prefKey = when (setting) {
            "解码方式" -> "hwdec"
            "字幕设置" -> "sub-scale"
            "播放速度" -> "speed"
            "默认播放方向" -> "default-orientation"
            "主题" -> THEME_PREF_KEY
            else -> "video-aspect-override"
        }
        val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE)
        var longPressSpeed by remember(setting) {
            mutableFloatStateOf((prefs.getString("long-press-speed", "2.0")?.toFloatOrNull() ?: 2f).coerceIn(1.5f, 8f))
        }
        // 主题当前值读内存里的 themeMode（和 prefs 同步），播放速度默认 1.0×。
        val current = when (setting) {
            "主题" -> themeMode
            "播放速度" -> prefs.getString(prefKey, "1.0")
            "默认播放方向" -> prefs.getString(prefKey, "auto")
            else -> prefs.getString(prefKey, null)
        }
        AlertDialog(
            onDismissRequest = { selectedSetting = null },
            title = { Text(setting) },
            text = {
                Column {
                    choices.forEach { choice ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (setting == "主题") onThemeChange(choice.second)
                                else prefs.edit().putString(prefKey, choice.second).apply()
                                selectedSetting = null
                            }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = current == choice.second, onClick = {
                                if (setting == "主题") onThemeChange(choice.second)
                                else prefs.edit().putString(prefKey, choice.second).apply()
                                selectedSetting = null
                            })
                            Spacer(Modifier.width(8.dp))
                            Text(choice.first, color = AppTheme.colors.text)
                        }
                    }
                    if (setting == "播放速度") {
                        var speedValue by remember(setting) { mutableFloatStateOf((prefs.getString("speed", "1.0")?.toFloatOrNull() ?: 1f).coerceIn(0.25f, 3f)) }
                        Text("当前：${String.format(java.util.Locale.US, "%.2f", speedValue)}×", color = AppTheme.colors.text, fontSize = 13.sp)
                        Slider(value = speedValue, onValueChange = { speedValue = it }, valueRange = 0.25f..3f,
                            onValueChangeFinished = { prefs.edit().putString("speed", String.format(java.util.Locale.US, "%.2f", speedValue)).apply() })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("0.25×", color = Muted, fontSize = 11.sp)
                            Text("恢复", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable {
                                speedValue = 1f; prefs.edit().putString("speed", "1.0").apply()
                            }.padding(6.dp))
                            Text("3.0×", color = Muted, fontSize = 11.sp)
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text("长按倍速（按住画面加速，松手恢复）", color = AppTheme.colors.text, fontSize = 13.sp)
                        Text("当前：${String.format(java.util.Locale.US, "%.1f", longPressSpeed)}×", color = AppTheme.colors.text, fontSize = 13.sp)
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
            confirmButton = { TextButton(onClick = { selectedSetting = null }) { Text("完成") } },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }

    if (showLauncherIconDialog) {
        val isLeaf = isLeafLauncherIcon(context)
        AlertDialog(
            onDismissRequest = { showLauncherIconDialog = false },
            title = { Text("启动器图标") },
            text = {
                Column {
                    listOf("矢量图标" to false, "叶子图标" to true).forEach { choice ->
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
                            Text(choice.first, color = AppTheme.colors.text)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("切换后部分桌面需稍等或重启桌面才刷新图标。", color = Muted, fontSize = 12.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showLauncherIconDialog = false }) { Text("完成") } },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false; urlError = null },
            title = { Text("打开网络媒体") },
            text = {
                Column {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it; urlError = null },
                        label = { Text("HTTP / HTTPS / FTP 地址") },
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
                        urlError = "地址须以 http://、https:// 或 ftp:// 开头"
                    }
                }) { Text("播放") }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false; urlError = null }) { Text("取消") }
            },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }

    if (showMpvConfEditor) {
        AlertDialog(
            onDismissRequest = { showMpvConfEditor = false },
            title = { Text("mpv.conf 高级参数") },
            text = {
                Column {
                    Text("保存在应用内部的 mpv.conf，下次播放时生效。", color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = mpvConfDraft,
                        onValueChange = { mpvConfDraft = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 420.dp),
                        placeholder = { Text("例如：\nhwdec=auto-safe\nsub-scale=1.0") },
                        singleLine = false
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { java.io.File(context.filesDir, "mpv.conf").writeText(mpvConfDraft) }
                        .onSuccess { mpvConfMessage = "已保存，下次播放时生效" }
                        .onFailure { mpvConfMessage = "保存失败：${it.localizedMessage ?: it.javaClass.simpleName}" }
                    showMpvConfEditor = false
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showMpvConfEditor = false }) { Text("取消") }
            },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }
    mpvConfMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { mpvConfMessage = null },
            title = { Text("高级设置") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { mpvConfMessage = null }) { Text("确定") } },
            containerColor = Panel,
            titleContentColor = AppTheme.colors.text,
            textContentColor = Muted
        )
    }
    fileOpMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { fileOpMessage = null },
            title = { Text("文件操作") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { fileOpMessage = null }) { Text("确定") } },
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
    var recentName by remember { mutableStateOf(recentPrefs.getString("name", "最近播放")) }
    var recentPosition by remember { mutableFloatStateOf(recentPrefs.getFloat("position", 0f)) }
    var history by remember { mutableStateOf(readPlaybackHistory(recentPrefs.getString("items", "[]"))) }
    LaunchedEffect(Unit) {
        recentUri = recentPrefs.getString("uri", null)
        recentName = recentPrefs.getString("name", "最近播放")
        recentPosition = recentPrefs.getFloat("position", 0f)
    }
    // 媒体库扫描/删除完成后同步刷新首页的最近播放状态。
    LaunchedEffect(library) {
        recentUri = recentPrefs.getString("uri", null)
        recentName = recentPrefs.getString("name", "最近播放")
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
            Text("播放记录  ›", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { history = readPlaybackHistory(recentPrefs.getString("items", "[]")); showHistory = true }.padding(6.dp))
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
                    ?: (recentPrefs.getFloat("duration", 0f) * 1000).toLong()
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
                Triple("▱", "默认播放方向", "默认播放方向"),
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
                    Text("×", color = Color(0xFFFF8888), fontSize = 22.sp, modifier = Modifier.clickable { history = history.filterNot { it.uri == item.uri }; recentPrefs.edit().putString("items", writePlaybackHistory(history)).apply(); if (recentUri == item.uri) { recentPrefs.edit().remove("uri").remove("name").remove("position").remove("duration").apply(); recentUri = null; recentName = null; recentPosition = 0f } }.padding(10.dp))
                }; HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .07f)) }
            } }, confirmButton = { TextButton(onClick = { history = emptyList(); recentPrefs.edit().putString("items", "[]").remove("uri").remove("name").remove("position").remove("duration").apply(); recentUri = null; recentName = null; recentPosition = 0f }) { Text("清空记录") } }, dismissButton = { TextButton(onClick = { showHistory = false }) { Text("关闭") } }, containerColor = Panel)
    }
    deleteSpace?.let { name ->
        AlertDialog(
            onDismissRequest = { deleteSpace = null },
            title = { Text("删除分类") },
            text = { Text("删除「${name}」分类？已加入该分类的媒体将恢复为待整理。") },
            confirmButton = { TextButton(onClick = {
                customSpaces = customSpaces - name
                spacePrefs.edit().putStringSet("custom", customSpaces.toSet()).apply()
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
                    spacePrefs.edit().putStringSet("custom", customSpaces.toSet()).apply()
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
                    spacePrefs.edit().putStringSet("custom", customSpaces.toSet()).apply()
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileSection(
    modifier: Modifier = Modifier, media: List<LibraryMedia>, status: String,
    onScan: () -> Unit, onPick: () -> Unit, onPlay: (String) -> Unit, initialFilter: String = "全部",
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
    var contentMode by remember { mutableStateOf(excludedPrefs.getString("content_mode", CONTENT_FILES)?.takeIf { it == CONTENT_FILES || it == CONTENT_FOLDERS } ?: CONTENT_FILES) }
    var layoutMode by remember { mutableStateOf(excludedPrefs.getString("view_mode", LAYOUT_LIST) ?: LAYOUT_LIST) }
    var sortMode by remember { mutableStateOf(excludedPrefs.getString("sort_mode", SORT_TITLE)?.takeIf { it == SORT_TITLE || it == SORT_DATE || it == SORT_LENGTH } ?: SORT_TITLE) }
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
                                            Text(if (item.mime.startsWith("video/")) "视频 · ${formatMediaDuration(item.duration)}" else "音频", color = Muted, fontSize = 10.sp)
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
                                            Text(if (item.mime.startsWith("audio/")) "音频" else "视频", color = Muted, fontSize = 10.sp)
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
    var layoutMode by remember { mutableStateOf(libraryPrefs.getString("view_mode", LAYOUT_LIST) ?: LAYOUT_LIST) }
    var sortMode by remember { mutableStateOf(libraryPrefs.getString("sort_mode", SORT_TITLE)?.takeIf { it == SORT_TITLE || it == SORT_DATE || it == SORT_LENGTH } ?: SORT_TITLE) }
    var sortAscending by remember { mutableStateOf(libraryPrefs.getBoolean("sort_ascending", defaultSortAscending(sortMode))) }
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
            val idx = libraryPrefs.getInt("cat_scroll_index_$filter", 0).coerceIn(0, maxOf(0, catRows - 1))
            val off = libraryPrefs.getInt("cat_scroll_offset_$filter", 0)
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
                                    Text(if (item.mime.startsWith("video/")) "视频 · ${formatMediaDuration(item.duration)}" else "音频", color = Muted, fontSize = 10.sp)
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
                                    Text(if (item.mime.startsWith("audio/")) "音频" else "视频", color = Muted, fontSize = 10.sp)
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
    onClear: () -> Unit,
    propertiesItem: LibraryMedia? = null
) {
    var showProperties by remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("已选 $count 项", color = AppTheme.colors.text, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
        if (count == 1 && propertiesItem != null) Text("属性", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { showProperties = true }.padding(8.dp))
        if (count == 1) Text("改名", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onRename() }.padding(8.dp))
        Text("移入分类", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onMove() }.padding(8.dp))
        if (onHide != null) Text("隐藏", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onHide() }.padding(8.dp))
        Text("删除", color = Color(0xFFFF7777), fontSize = 13.sp, modifier = Modifier.clickable { onDelete() }.padding(8.dp))
        Text("✕", color = Muted, fontSize = 16.sp, modifier = Modifier.clickable { onClear() }.padding(8.dp))
    }
    if (showProperties && propertiesItem != null) {
        val item = propertiesItem
        AlertDialog(onDismissRequest = { showProperties = false }, title = { Text("媒体属性") },
            text = { Column {
                Text("名称：${item.name}", color = AppTheme.colors.text, fontSize = 13.sp)
                Text("路径：${item.folder}", color = Muted, fontSize = 12.sp)
                Text("大小：${if (item.size > 0) String.format(java.util.Locale.US, "%.1f MB", item.size / 1048576.0) else "未知"}", color = Muted, fontSize = 12.sp)
                Text("时长：${formatMediaDuration(item.duration)}", color = Muted, fontSize = 12.sp)
                if (item.width > 0 && item.height > 0) Text("分辨率：${item.width}×${item.height}", color = Muted, fontSize = 12.sp)
                Text("类型：${item.mime}", color = Muted, fontSize = 12.sp)
                if (item.modified > 0) Text("修改时间：${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(item.modified * 1000))}", color = Muted, fontSize = 12.sp)
            } },
            confirmButton = { TextButton(onClick = { showProperties = false }) { Text("关闭") } },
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
            error = "地址须以 http://、https:// 或 ftp:// 开头"
            return
        }
        error = null
        history = listOf(trimmed) + history.filterNot { it == trimmed }
        prefs.edit().putString("items", writeStringList(history)).apply()
        onPlay(trimmed)
    }
    Column(modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("网络播放", color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("输入媒体地址直接播放，支持 HTTP / HTTPS / FTP", color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(22.dp))
        OutlinedTextField(
            value = address,
            onValueChange = { address = it; error = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("HTTP / HTTPS / FTP 地址") },
            placeholder = { Text("https://example.com/video.mp4") },
            singleLine = true
        )
        error?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(message, color = Color(0xFFFF8888), fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = { open(address) }, modifier = Modifier.fillMaxWidth()) { Text("打开并播放") }
        Spacer(Modifier.height(26.dp))
        Text("最近使用", color = AppTheme.colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        if (history.isEmpty()) {
            Text("还没有打开过的网络地址", color = Muted, fontSize = 12.sp)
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
    Column(modifier.fillMaxSize().background(Bg).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = AppTheme.colors.text, fontSize = 24.sp, modifier = Modifier.clickable { onBack() }.padding(end = 16.dp))
            Text("列表", color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(22.dp))
        Text("外观", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        ListToggleRow("向下滚动到上次播放的媒体", "自动滚动到上次播放媒体的位置。", scrollToLast) { scrollToLast = it; prefs.edit().putBoolean("scroll_to_last_played", it).apply() }
        ListToggleRow("选择缩略图", "触摸缩略图或图标切换到选择模式。", thumbnailSelect) { thumbnailSelect = it; prefs.edit().putBoolean("thumbnail_select", it).apply() }
        ListToggleRow("Show local playback history", "Display recent local playback history on the home page.", showHistory) { showHistory = it; prefs.edit().putBoolean("show_local_history", it).apply() }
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
        ListToggleRow("识别 .nomedia", "若文件夹或其上级文件夹中存在\".nomedia\"文件，则从视频列表排除此文件夹中任何媒体文件", respectNomedia) { respectNomedia = it; prefs.edit().putBoolean("respect_nomedia", it).apply(); onRescan() }
        Spacer(Modifier.height(22.dp))
        Text("字幕", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        ListValueRow("字幕文件夹", "播放器选字幕与自动加载同名字幕时查找的文件夹", if (subtitleFolderCount == 0) "未设置" else "${subtitleFolderCount}个") { onOpenSubtitleFolders() }
        ListToggleRow("同名字幕自动加载", "播放视频时自动加载与视频同名的字幕。", autoLoadSubtitle) { autoLoadSubtitle = it; subtitlePrefs.edit().putBoolean("auto_load", it).apply() }
    }
    if (showNewDialog) {
        AlertDialog(onDismissRequest = { showNewDialog = false }, title = { Text("\"NEW\"标签显示时长") },
            text = {
                Column {
                    listOf("关闭" to 0, "1天" to 1, "3天" to 3, "7天" to 7, "30天" to 30).forEach { (label, days) ->
                        Row(Modifier.fillMaxWidth().clickable { newDays = days; prefs.edit().putInt("new_label_days", days).apply(); showNewDialog = false }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = newDays == days, onClick = { newDays = days; prefs.edit().putInt("new_label_days", days).apply(); showNewDialog = false })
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
            Text("文件夹", color = AppTheme.colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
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
                Text("排除音乐", color = AppTheme.colors.text, fontSize = 15.sp)
                Text("媒体库不显示音频文件，只留视频", color = Muted, fontSize = 12.sp)
            }
        }
        HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
        Spacer(Modifier.height(8.dp))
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
            Text("添加", color = Accent, fontSize = 15.sp, modifier = Modifier.clickable { onAdd() }.padding(10.dp))
            Text("隐藏/恢复", color = if (selected.isEmpty()) Muted else Accent, fontSize = 15.sp, modifier = Modifier.clickable(enabled = selected.isNotEmpty()) { onToggleHidden(selected); selected = emptySet() }.padding(10.dp))
            Text("移除", color = if (selected.isEmpty()) Muted else Accent, fontSize = 15.sp, modifier = Modifier.clickable(enabled = selected.isNotEmpty()) { onRemove(selected); selected = emptySet() }.padding(10.dp))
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
    return if (folder == "设备媒体" || folder.isBlank()) root else "$root/$folder"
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
    val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return "无法读取文件夹"
    if (!docId.startsWith("primary:")) return "暂只支持内置存储文件夹"
    val relative = docId.removePrefix("primary:").trimEnd('/')
    if (relative.isEmpty()) return "请选择一个子文件夹"
    runCatching { context.contentResolver.takePersistableUriPermission(treeUri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }.onFailure { return "授权保存失败，请重试" }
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