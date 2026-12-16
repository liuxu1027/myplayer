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

internal const val CONTENT_ALL_FOLDERS = "全部文件夹"
internal const val CONTENT_FILES = "文件"
internal const val CONTENT_FOLDERS = "文件夹"
internal const val LAYOUT_LIST = "列表"
internal const val LAYOUT_GRID = "网格"
internal const val LAYOUT_THUMBNAIL = "缩略图"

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

    fun updatePipAspect(ratio: android.util.Rational) {
        val aspect = ratio.numerator.toFloat() / ratio.denominator
        if (!aspect.isFinite() || aspect !in 0.42..2.39) return
        val width = 1000
        val height = (width / aspect).toInt().coerceIn(420, 2380)
        pipAspectRatio = android.util.Rational(width, height)
        refreshPipParams()
    }

    // PiP 小窗按钮刷新：播放/暂停图标随状态变；进 PiP、切歌/暂停、画面比例变时都调
    fun refreshPipParams() {
        if (pipMode && android.os.Build.VERSION.SDK_INT >= 26) {
            runCatching { setPictureInPictureParams(buildPipParams(this, pipAspectRatio, pipPlaying)) }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (playerActive && !backgroundAudioActive && android.os.Build.VERSION.SDK_INT >= 26) {
            enterPictureInPictureMode(buildPipParams(this, pipAspectRatio, pipPlaying))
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
                            appContext.getSharedPreferences(PreferenceFiles.PLAYER_SETTINGS, android.content.Context.MODE_PRIVATE).edit().putString(THEME_PREF_KEY, newMode).apply()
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
    val navigation = remember { AppNavigationState(initialUri) }
    var selectedTab by navigation.selectedTab
    var currentUri by navigation.currentUri
    var resumePositionMs by navigation.resumePositionMs
    var currentQueue by navigation.currentQueue
    // 统一播放器入口：切换媒体时同步保存续播位置与播放队列。
    fun playUri(uri: String, positionMs: Long = 0L, queue: List<String>? = null) =
        navigation.play(uri, positionMs, queue)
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
    val libraryVisibility = remember(context) { MediaLibraryVisibilityState(context) }
    val libraryPrefs = libraryVisibility.libraryPrefs
    val privatePrefs = libraryVisibility.privatePrefs
    var allLibrary by remember { mutableStateOf<List<LibraryMedia>>(emptyList()) }
    var hiddenFolders by libraryVisibility.hiddenFolders
    var privateUris by libraryVisibility.privateUris
    var privateRecords by libraryVisibility.privateRecords
    var removedFolders by libraryVisibility.removedFolders
    var addedFolders by libraryVisibility.addedFolders
    var nomediaFolders by libraryVisibility.nomediaFolders
    var settingsPage by remember { mutableStateOf("main") }
    fun applyLibraryFilter() { library = libraryVisibility.filter(allLibrary) }
    fun setPrivate(uris: List<String>, hidden: Boolean) {
        libraryVisibility.setPrivate(uris, hidden)
        applyLibraryFilter()
    }
    fun setFolderHidden(folder: String, hidden: Boolean) {
        libraryVisibility.setFolderHidden(folder, hidden)
        applyLibraryFilter()
    }
    fun removeFolder(folder: String) {
        libraryVisibility.removeFolder(folder)
        applyLibraryFilter()
    }
    fun addFolder(folder: String) {
        libraryVisibility.addFolder(folder)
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
                val respectNomedia = context.getSharedPreferences(PreferenceFiles.LIST_SETTINGS, android.content.Context.MODE_PRIVATE).getBoolean(PreferenceKeys.RESPECT_NOMEDIA, true)
                val nomedia = if (respectNomedia) scanned.map { it.folder }.toSet().filter { folderHasNomedia(it) }.toSet() else emptySet()
                scanned to nomedia
            }
            allLibrary = scanned
            nomediaFolders = nomedia

            // 清理失效的本地播放历史。网络地址不做存在性检查，避免误删网络播放记录。
            withContext(Dispatchers.IO) {
                val prefs = context.getSharedPreferences(PreferenceFiles.RECENT_PLAYBACK, android.content.Context.MODE_PRIVATE)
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
                val stored = readPlaybackHistory(prefs.getString(PreferenceKeys.ITEMS, "[]"))
                val validHistory = stored.filter { entry -> localUriStillExists(entry.uri) != false }
                if (validHistory.size != stored.size) {
                    prefs.edit().putString(PreferenceKeys.ITEMS, writePlaybackHistory(validHistory)).apply()
                }
                val latestUri = prefs.getString(PreferenceKeys.URI, null)
                if (latestUri != null && localUriStillExists(latestUri) == false) {
                    prefs.edit().remove(PreferenceKeys.URI).remove(PreferenceKeys.NAME).remove(PreferenceKeys.POSITION).remove(PreferenceKeys.DURATION).apply()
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
        val prefs = context.getSharedPreferences(PreferenceFiles.RECENT_PLAYBACK, android.content.Context.MODE_PRIVATE)
        val stored = readPlaybackHistory(prefs.getString(PreferenceKeys.ITEMS, "[]"))
        val valid = stored.filterNot { it.uri in removed }
        val editor = prefs.edit()
        if (valid.size != stored.size) editor.putString(PreferenceKeys.ITEMS, writePlaybackHistory(valid))
        if (prefs.getString(PreferenceKeys.URI, null)?.let { it in removed } == true) {
            editor.remove(PreferenceKeys.URI).remove(PreferenceKeys.NAME).remove(PreferenceKeys.POSITION).remove(PreferenceKeys.DURATION)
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
    // 忘记 PIN 重置：清 PIN，并把隐藏的文件全部移回正常列表（改名的改回原名）
    fun resetPrivatePin() {
        writePinHash(context, null)
        requestUnhide(privateUris.toList())
    }
    LaunchedEffect(Unit) {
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
        PlayerEntry(
            uri = currentUri!!,
            queue = currentQueue ?: library.filter { it.mime.startsWith("video/") }.map { it.uri },
            resumePositionMs = resumePositionMs,
            onBack = { currentUri = null; resumePositionMs = 0L },
            onSelectMedia = { playUri(it, 0L, currentQueue) },
            onVideoAspectChanged = { (context as? MainActivity)?.updatePipAspect(it) },
            onBackgroundAudioChanged = { enabled -> (context as? MainActivity)?.let { act -> act.backgroundAudioActive = enabled } },
            onPlayingChanged = { playing -> (context as? MainActivity)?.let { act -> act.pipPlaying = playing; act.refreshPipParams() } },
            pipAspectRatio = activity?.pipAspectRatio ?: android.util.Rational(16, 9)
        )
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
                        onToggleHidden = { selected -> selected.forEach { folder -> setFolderHidden(folder, folder !in hiddenFolders) } },
                        onRemove = { selected -> selected.forEach { folder -> removeFolder(folder) } },
                        onAdd = { folderPicker.launch(null) },
                        onRefresh = { refreshLibrary() }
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
            "主题" -> listOf("深色" to THEME_DARK, "浅色线条" to THEME_LIGHT)
            else -> listOf("自动画面比例" to "no", "强制 16:9" to "16:9", "强制 4:3" to "4:3")
        }
        val prefKey = when (setting) {
            "解码方式" -> "hwdec"
            "字幕设置" -> "sub-scale"
            "播放速度" -> "speed"
            "主题" -> THEME_PREF_KEY
            else -> "video-aspect-override"
        }
        val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences(PreferenceFiles.PLAYER_SETTINGS, android.content.Context.MODE_PRIVATE)
        var longPressSpeed by remember(setting) {
            mutableFloatStateOf((prefs.getString(PreferenceKeys.LONG_PRESS_SPEED, "2.0")?.toFloatOrNull() ?: 2f).coerceIn(1.5f, 8f))
        }
        var playbackSpeed by remember(setting) {
            mutableFloatStateOf((prefs.getString(PreferenceKeys.SPEED, "1.0")?.toFloatOrNull() ?: 1f).coerceIn(0.5f, 3f))
        }
        // 主题当前值读内存里的 themeMode（和 prefs 同步），播放速度默认 1.0×。
        val current = when (setting) {
            "主题" -> themeMode
            "播放速度" -> prefs.getString(prefKey, "1.0")
            else -> prefs.getString(prefKey, null)
        }
        AlertDialog(
            onDismissRequest = { selectedSetting = null },
            title = { Text(setting) },
            text = {
                Column {
                    if (setting == "播放速度") {
                        Text(
                            "当前播放速度：${String.format(java.util.Locale.US, "%.2f", playbackSpeed).trimEnd('0').trimEnd('.')}×",
                            color = AppTheme.colors.text,
                            fontSize = 15.sp
                        )
                        Slider(
                            value = playbackSpeed,
                            onValueChange = { playbackSpeed = it },
                            valueRange = 0.5f..3f,
                            steps = 9,
                            onValueChangeFinished = {
                                prefs.edit().putString(
                                    PreferenceKeys.SPEED,
                                    String.format(java.util.Locale.US, "%.2f", playbackSpeed).trimEnd('0').trimEnd('.')
                                ).apply()
                            }
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("0.5×", color = Muted, fontSize = 11.sp)
                            Text("3.0×", color = Muted, fontSize = 11.sp)
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    } else {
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
                    }
                    if (setting == "播放速度") {
                        Text("长按倍速（按住画面加速，松手恢复）", color = AppTheme.colors.text, fontSize = 13.sp)
                        Text("当前：${String.format(java.util.Locale.US, "%.1f", longPressSpeed)}×", color = AppTheme.colors.text, fontSize = 13.sp)
                        Slider(
                            value = longPressSpeed,
                            onValueChange = { longPressSpeed = it },
                            valueRange = 1.5f..8f,
                            steps = 12,
                            onValueChangeFinished = {
                                prefs.edit().putString(PreferenceKeys.LONG_PRESS_SPEED, String.format(java.util.Locale.US, "%.1f", longPressSpeed)).apply()
                            }
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("1.5×", color = Muted, fontSize = 11.sp)
                            Text("8.0×", color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (setting == "播放速度") {
                        prefs.edit().putString(
                            PreferenceKeys.SPEED,
                            String.format(java.util.Locale.US, "%.2f", playbackSpeed).trimEnd('0').trimEnd('.')
                        ).apply()
                    }
                    selectedSetting = null
                }) { Text("完成") }
            },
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
    val prefs = remember { context.getSharedPreferences(PreferenceFiles.NETWORK_HISTORY, android.content.Context.MODE_PRIVATE) }
    var address by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(readStringList(prefs.getString(PreferenceKeys.ITEMS, "[]"))) }
    fun isPlayable(value: String) = value.startsWith("http://") || value.startsWith("https://") || value.startsWith("ftp://")
    fun open(value: String) {
        val trimmed = value.trim()
        if (!isPlayable(trimmed)) {
            error = "地址须以 http://、https:// 或 ftp:// 开头"
            return
        }
        error = null
        history = listOf(trimmed) + history.filterNot { it == trimmed }
        prefs.edit().putString(PreferenceKeys.ITEMS, writeStringList(history)).apply()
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
                    Text("×", color = Muted, fontSize = 20.sp, modifier = Modifier.clickable { history = history.filterNot { it == item }; prefs.edit().putString(PreferenceKeys.ITEMS, writeStringList(history)).apply() }.padding(6.dp))
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

internal fun formatMediaDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%02d:%02d:%02d".format(java.util.Locale.US, hours, minutes, seconds)
    else "%02d:%02d".format(java.util.Locale.US, minutes, seconds)
}

// “NEW”标签：文件修改时间在设定天数以内（0 = 关闭）
internal fun isNewMedia(item: LibraryMedia, days: Int): Boolean {
    if (days <= 0 || item.modified <= 0L) return false
    val nowSec = System.currentTimeMillis() / 1000
    return nowSec - item.modified < days * 86400L
}
