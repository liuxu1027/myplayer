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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.myplayer.player.MpvPlayer
import com.example.myplayer.player.MediaTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val PlayerAccent = Color(0xFF83DCCB)
private val PlayerMuted = Color(0xFF9AA8B5)

@Composable
fun PlayerScreen(
    uri: String,
    onBack: () -> Unit,
    queue: List<String> = listOf(uri),
    onSelectMedia: (String) -> Unit = {},
    resumePositionMs: Long = 0L,
    onVideoAspectChanged: (android.util.Rational) -> Unit = {},
    onBackgroundAudioChanged: (Boolean) -> Unit = {},
    pipAspectRatio: android.util.Rational = android.util.Rational(16, 9)
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val player = remember(uri) { MpvPlayer() }
    val activity = context as? android.app.Activity
    val view = LocalView.current
    val pipMode = (activity as? MainActivity)?.pipMode ?: false
    val displayName = remember(uri) { var n = uri.substringAfterLast('/').substringBefore('?'); runCatching { context.contentResolver.query(android.net.Uri.parse(uri), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) n = it.getString(0) ?: n } }; n.ifBlank { "媒体播放" } }
    BackHandler(enabled = true) { onBack() }

    // Immersive playback: hide both status and navigation bars, then restore
    // the previous system UI state when leaving the player.
    DisposableEffect(activity, view) {
        val window = activity?.window
        val decor = window?.decorView
        val oldVisibility = decor?.systemUiVisibility ?: 0
        if (decor != null) {
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            if (decor != null) {
                @Suppress("DEPRECATION")
                decor.systemUiVisibility = oldVisibility
            }
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // libmpv 初始化三态：0=初始化中 1=成功 2=失败（初始化中不显示失败文案）
    var initState by remember { mutableStateOf(0) }
    val ready = initState == 1
    var surfaceReady by remember(uri) { mutableStateOf(false) }
    var mediaLoadStarted by remember(uri) { mutableStateOf(false) }
    var playing by remember { mutableStateOf(true) }
    var controlsVisible by remember { mutableStateOf(true) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }
    var videoAspect by remember { mutableFloatStateOf(16f / 9f) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var videoFps by remember { mutableFloatStateOf(0f) }
    var videoBitrate by remember { mutableLongStateOf(-1L) }
    var videoCodec by remember { mutableStateOf("") }
    var tracks by remember { mutableStateOf<List<MediaTrack>>(emptyList()) }
    var infoPanelVisible by remember { mutableStateOf(false) }
    var fileSize by remember { mutableLongStateOf(-1L) }
    val mediaMime = remember(uri) { runCatching { context.contentResolver.getType(android.net.Uri.parse(uri)) }.getOrNull().orEmpty() }
    var activeTool by remember { mutableStateOf<String?>(null) }
    var subtitleSettingsVisible by remember { mutableStateOf(false) }
    val playerPrefs = remember { context.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE) }
    var subtitleScale by remember { mutableFloatStateOf(playerPrefs.getString("sub-scale", "1.0")?.toFloatOrNull() ?: 1f) }
    var subtitleDelay by remember { mutableFloatStateOf(playerPrefs.getString("sub-delay", "0")?.toFloatOrNull() ?: 0f) }
    var subtitlePosition by remember { mutableFloatStateOf(playerPrefs.getString("sub-pos", "100")?.toFloatOrNull() ?: 100f) }
    var subtitleBorder by remember { mutableFloatStateOf(playerPrefs.getString("sub-border-size", "2.0")?.toFloatOrNull() ?: 2f) }
    var subtitleBold by remember { mutableStateOf(playerPrefs.getString("sub-bold", "no") == "yes") }
    var subtitleColor by remember { mutableStateOf(playerPrefs.getString("sub-color", "#FFFFFF") ?: "#FFFFFF") }
    // 画面设置：持久化偏好（player_settings），初始化时统一刷进 mpv；滑块拖动即实时生效
    var pictureSettingsVisible by remember { mutableStateOf(false) }
    var picBrightness by remember { mutableFloatStateOf(playerPrefs.getString("brightness", "0")?.toFloatOrNull() ?: 0f) }
    var picContrast by remember { mutableFloatStateOf(playerPrefs.getString("contrast", "0")?.toFloatOrNull() ?: 0f) }
    var picSaturation by remember { mutableFloatStateOf(playerPrefs.getString("saturation", "0")?.toFloatOrNull() ?: 0f) }
    var picGamma by remember { mutableFloatStateOf(playerPrefs.getString("gamma", "0")?.toFloatOrNull() ?: 0f) }
    var picHue by remember { mutableFloatStateOf(playerPrefs.getString("hue", "0")?.toFloatOrNull() ?: 0f) }
    var picPanscan by remember { mutableFloatStateOf(playerPrefs.getString("panscan", "0")?.toFloatOrNull() ?: 0f) }
    var videoRotate by remember { mutableIntStateOf(playerPrefs.getString("video-rotate", "0")?.toIntOrNull() ?: 0) }
    var deinterlaceOn by remember { mutableStateOf(playerPrefs.getString("deinterlace", "no") == "yes") }
    var debandOn by remember { mutableStateOf(playerPrefs.getString("deband", "no") == "yes") }
    var sharpness by remember { mutableFloatStateOf(playerPrefs.getString("sharpness", "0")?.toFloatOrNull() ?: 0f) }
    // 声音设置：同上持久化；音效走 af 滤镜链
    var volumeBoost by remember { mutableFloatStateOf(playerPrefs.getString("volume-boost", "100")?.toFloatOrNull() ?: 100f) }
    var audioDelay by remember { mutableFloatStateOf(playerPrefs.getString("audio-delay", "0")?.toFloatOrNull() ?: 0f) }
    var dynaudnormOn by remember { mutableStateOf(playerPrefs.getString("dynaudnorm", "no") == "yes") }
    var extrastereoOn by remember { mutableStateOf(playerPrefs.getString("extrastereo", "no") == "yes") }
    var earwaxOn by remember { mutableStateOf(playerPrefs.getString("earwax", "no") == "yes") }
    var bassGain by remember { mutableFloatStateOf(playerPrefs.getString("bass-gain", "0")?.toFloatOrNull() ?: 0f) }
    var trebleGain by remember { mutableFloatStateOf(playerPrefs.getString("treble-gain", "0")?.toFloatOrNull() ?: 0f) }
    val scope = rememberCoroutineScope()
    var gestureHint by remember { mutableStateOf("") }
    // 切歌后清掉：外挂字幕名只属于当前视频
    var externalSubtitleName by remember(uri) { mutableStateOf("") }
    // 发起选择时记下当时的 uri；选完若已切歌就丢弃，避免字幕写到新视频上
    var subtitleTargetUri by remember { mutableStateOf("") }
    // 外挂字幕加载（系统选择器 / 播放器内选字幕窗口 / 同名自动加载共用）：复制到 cache 后调 addSubtitle
    fun loadExternalSubtitle(picked: Uri, displayName: String? = null, silent: Boolean = false) {
        val targetUri = uri
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val display = displayName ?: context.contentResolver.query(picked, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    val ext = display?.substringAfterLast('.', "srt")?.lowercase()?.takeIf { it in listOf("srt", "ass", "ssa", "vtt", "sub", "smi") } ?: "srt"
                    // 复用固定文件名，写之前删掉旧的 external_subtitle_* 缓存，不再每选一次多一个文件
                    context.cacheDir.listFiles { f -> f.name.startsWith("external_subtitle") }?.forEach { it.delete() }
                    val stream = context.contentResolver.openInputStream(picked) ?: return@runCatching null
                    val target = java.io.File(context.cacheDir, "external_subtitle.$ext")
                    stream.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                    target.absolutePath to (display ?: target.name)
                }.getOrNull()
            }
            if (loaded == null) {
                if (!silent) gestureHint = "字幕文件读取失败"
                return@launch
            }
            if (targetUri != uri) return@launch
            // MpvPlayer.addSubtitle 按 JNI sub-add 返回值返回 Boolean（另一侧改造中）；只在成功时显示已加载
            val ok = player.addSubtitle(loaded.first)
            if (ok) {
                externalSubtitleName = loaded.second
                if (silent) gestureHint = "已自动加载字幕：${loaded.second}"
            } else if (!silent) {
                gestureHint = "字幕加载失败，请换一个文件试试"
            }
        }
    }
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked == null || subtitleTargetUri != uri) return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.takePersistableUriPermission(picked, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        loadExternalSubtitle(picked)
    }
    // 字幕文件夹（设置 > 列表里设定）：播放器内选字幕窗口与同名自动加载都从这里找
    var subtitleFolderUris by remember { mutableStateOf(readSubtitleFolderUris(context)) }
    // 播放器内选字幕窗口：false=字幕设置页，true=文件列表页
    var subtitleFilePickerMode by remember { mutableStateOf(false) }
    var subtitleFiles by remember { mutableStateOf<List<SubtitleFile>?>(null) }
    val videoBaseName = displayName.substringBeforeLast('.', displayName)
    // 选字幕窗口里的“＋ 添加文件夹”：授权一次就记住
    val subtitleFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        treeUri?.let {
            val err = addSubtitleFolder(context, it)
            if (err == null) {
                subtitleFolderUris = readSubtitleFolderUris(context)
                scope.launch { subtitleFiles = withContext(Dispatchers.IO) { sortSubtitleFiles(listSubtitleFiles(context, subtitleFolderUris), videoBaseName) } }
            } else {
                gestureHint = err
            }
        }
    }
    var landscape by remember { mutableStateOf(false) }
    // 横屏时屏幕高度只有约 360dp，弹窗内容限高 200dp 才能把标题和“完成”都露出来；竖屏保持 520dp
    val isLandscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var loopEnabled by remember(uri) { mutableStateOf(false) }
    var abStart by remember(uri) { mutableFloatStateOf(-1f) }
    var abEnd by remember(uri) { mutableFloatStateOf(-1f) }
    var timerMinutes by remember { mutableIntStateOf(0) }
    var timerActive by remember { mutableStateOf(false) }
    var timerEndMs by remember { mutableLongStateOf(0L) }
    var timerRemainingSec by remember { mutableIntStateOf(0) }
    // Round-2：倍速按钮显示当前值；画面比例循环（0=适应 1=拉伸 2=裁剪）；更多改内联展开
    var speedLabel by remember { mutableStateOf(playerPrefs.getString("speed", "1.0") ?: "1.0") }
    var aspectMode by remember { mutableIntStateOf(0) }
    var moreExpanded by remember { mutableStateOf(false) }
    var moreSub by remember { mutableStateOf<String?>(null) }
    var gestureHintDurationMs by remember { mutableLongStateOf(850L) }
    var leftHanded by remember { mutableStateOf(false) }
    var backgroundAudio by remember(uri) { mutableStateOf(false) }
    var flipH by remember(uri) { mutableStateOf(false) }
    var flipV by remember(uri) { mutableStateOf(false) }
    // 视频滤镜链：翻转 + 锐化拼在同一条 vf 里（vf 是一整条，单独写会互相覆盖；切歌时 remember(uri) 的翻转自动归零，锐化是持久偏好）
    val applyVideoFilters = {
        val parts = mutableListOf<String>()
        if (flipH) parts += "hflip"
        if (flipV) parts += "vflip"
        if (sharpness > 0f) parts += "unsharp=5:5:${String.format(java.util.Locale.US, "%.2f", sharpness)}"
        player.setProperty("vf", parts.joinToString(","))
    }
    // 音频滤镜链：动态均衡 / 立体声扩展 / 耳机串音 / 低音高音拼在同一条 af 里
    val applyAudioFilters = {
        val parts = mutableListOf<String>()
        if (dynaudnormOn) parts += "dynaudnorm"
        if (extrastereoOn) parts += "extrastereo"
        if (earwaxOn) parts += "earwax"
        if (bassGain != 0f) parts += "equalizer=f=100:width_type=o:width=2:g=${String.format(java.util.Locale.US, "%.1f", bassGain)}"
        if (trebleGain != 0f) parts += "equalizer=f=10000:width_type=o:width=2:g=${String.format(java.util.Locale.US, "%.1f", trebleGain)}"
        player.setProperty("af", parts.joinToString(","))
    }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var seekPreview by remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(gestureHint, seekPreview, gestureHintDurationMs) {
        if (gestureHint.isNotBlank() && seekPreview < 0f) {
            delay(gestureHintDurationMs)
            gestureHint = ""
            gestureHintDurationMs = 850L
        }
    }
    // Round-2 截屏：mpv 先存到应用私有目录（一定能写），再复制进系统相册 Pictures/Screenshots，提示完整路径
    val takeScreenshot = {
        scope.launch {
            gestureHint = "正在保存截屏…"
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = java.io.File(context.filesDir, "screenshots").apply { if (!exists()) mkdirs() }
                    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                    val stage = java.io.File(dir, "MyPlayer_$stamp.png")
                    if (!player.screenshotToFile(stage.absolutePath)) return@runCatching "截屏失败：mpv 未能保存画面"
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, stage.name)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png")
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Screenshots")
                            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                    }
                    val collection = if (android.os.Build.VERSION.SDK_INT >= 29) android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    val dest = context.contentResolver.insert(collection, values)
                        ?: return@runCatching "截屏失败：无法创建相册文件"
                    context.contentResolver.openOutputStream(dest)?.use { out -> stage.inputStream().use { it.copyTo(out) } }
                        ?: return@runCatching "截屏失败：无法写入相册"
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        context.contentResolver.update(dest, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    }
                    stage.delete()
                    "已保存到 Pictures/Screenshots/${stage.name}"
                }.getOrElse { "截屏失败：${it.localizedMessage ?: it.javaClass.simpleName}" }
            }
            gestureHintDurationMs = 4000L
            gestureHint = saved
        }
    }
    var videoZoom by remember { mutableFloatStateOf(0f) }
    var videoPanX by remember { mutableFloatStateOf(0f) }
    var videoPanY by remember { mutableFloatStateOf(0f) }
    val audioManager = remember { context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager }
    val latestPlaying by rememberUpdatedState(playing)
    val latestPosition by rememberUpdatedState(position)
    val latestDuration by rememberUpdatedState(duration)
    val latestQueue by rememberUpdatedState(queue)
    val latestOnSelectMedia by rememberUpdatedState(onSelectMedia)
    var eofNotice by remember(uri) { mutableStateOf(false) }
    // 播放历史只在暂停/切歌/退出时写一次，不再每秒重建 JSON 写盘；
    // updated 字段用于按更新时间排序（最新在前），不再是摆设
    val saveHistory = {
        val p = latestPosition
        val d = latestDuration
        if (p > 0f) {
            val prefs = context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE)
            prefs.edit().putString("uri", uri).putString("name", displayName)
                .putFloat("position", p).putFloat("duration", d).apply()
            val oldHistory = runCatching { org.json.JSONArray(prefs.getString("items", "[]") ?: "[]") }.getOrDefault(org.json.JSONArray())
            val rest = (0 until oldHistory.length()).mapNotNull { oldHistory.optJSONObject(it) }
                .filter { it.optString("uri") != uri }
                .sortedByDescending { it.optLong("updated", 0L) }
            val newHistory = org.json.JSONArray()
                .put(org.json.JSONObject().put("uri", uri).put("name", displayName).put("position", p).put("duration", d).put("updated", System.currentTimeMillis()))
            rest.take(29).forEach { newHistory.put(it) }
            prefs.edit().putString("items", newHistory.toString()).apply()
        }
    }

    LaunchedEffect(playing) {
        if (playing) eofNotice = false else saveHistory()
    }
    var brightness by remember {
        mutableFloatStateOf(runCatching { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f).coerceIn(0.02f, 1f))
    }

    // Pause on screen-off and resume only if playback was active before locking.
    DisposableEffect(player, context) {
        var resumeAfterUnlock = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        resumeAfterUnlock = latestPlaying
                        if (resumeAfterUnlock) {
                            player.setPaused(true)
                            playing = false
                        }
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        if (resumeAfterUnlock) {
                            player.setPaused(false)
                            playing = true
                            resumeAfterUnlock = false
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, android.content.Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }


    // Brightness set by gestures is player-window-only. PiP returns to system brightness.
    var wasPip by remember { mutableStateOf(false) }
    LaunchedEffect(pipMode) {
        val window = activity?.window ?: return@LaunchedEffect
        if (pipMode && !wasPip) {
            val attrs = window.attributes
            attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = attrs
        } else if (!pipMode && wasPip) {
            val attrs = window.attributes
            attrs.screenBrightness = brightness
            window.attributes = attrs
        }
        wasPip = pipMode
    }

    DisposableEffect(player, uri) {
        initState = if (player.initialize(context)) 1 else 2
        if (initState == 1) {
            // 播到结尾：JNI 事件循环回调（MpvPlayer.onEofReached，另一侧改造中）
            player.onEofReached = {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    playing = false
                    eofNotice = true
                    val idx = latestQueue.indexOf(uri)
                    if (idx >= 0 && idx < latestQueue.lastIndex) {
                        latestOnSelectMedia(latestQueue[idx + 1])
                    } else {
                        gestureHint = "播放已结束"
                    }
                }
            }
            // mpv.conf 编辑器（MainActivity 侧）与播放器共用此文件；不存在时跳过
            val confFile = java.io.File(context.filesDir, "mpv.conf")
            if (confFile.exists()) player.loadConfigFile(confFile.absolutePath)
            val prefs = context.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE)
            // MKV/WebM files can contain codecs or profiles that trigger device-specific
            // MediaCodec failures on some Android devices. Use FFmpeg software decoding
            // for these containers; keep the user's selected decoder for other formats.
            val container = displayName.substringAfterLast('.', "").lowercase()
            val configuredHwdec = prefs.getString("hwdec", "auto-safe") ?: "auto-safe"
            val effectiveHwdec = if (container == "mkv" || container == "webm") "no" else configuredHwdec
            player.setProperty("hwdec", effectiveHwdec)
            player.setProperty("keepaspect", "yes")
            player.setProperty("brightness", prefs.getString("brightness", "0") ?: "0")
            player.setProperty("contrast", prefs.getString("contrast", "0") ?: "0")
            player.setProperty("saturation", prefs.getString("saturation", "0") ?: "0")
            player.setProperty("gamma", prefs.getString("gamma", "0") ?: "0")
            player.setProperty("hue", prefs.getString("hue", "0") ?: "0")
            player.setProperty("panscan", prefs.getString("panscan", "0") ?: "0")
            player.setProperty("video-rotate", prefs.getString("video-rotate", "0") ?: "0")
            player.setProperty("deinterlace", prefs.getString("deinterlace", "no") ?: "no")
            player.setProperty("deband", prefs.getString("deband", "no") ?: "no")
            // 音量增益走 mpv 音量（手势调的是系统音量，两者是乘积关系）：先把上限提到 200%，再按偏好设音量
            player.setProperty("volume-max", "200")
            player.setProperty("volume", prefs.getString("volume-boost", "100") ?: "100")
            player.setProperty("audio-delay", prefs.getString("audio-delay", "0") ?: "0")
            player.setProperty("video-zoom", "0")
            player.setProperty("video-pan-x", "0")
            player.setProperty("video-pan-y", "0")
            player.setProperty("sub-scale", prefs.getString("sub-scale", "1.0") ?: "1.0")
            player.setProperty("sub-delay", prefs.getString("sub-delay", "0") ?: "0")
            player.setProperty("sub-pos", prefs.getString("sub-pos", "100") ?: "100")
            player.setProperty("sub-border-size", prefs.getString("sub-border-size", "2.0") ?: "2.0")
            player.setProperty("sub-color", prefs.getString("sub-color", "#FFFFFF") ?: "#FFFFFF")
            player.setProperty("sub-border-color", prefs.getString("sub-border-color", "#000000") ?: "#000000")
            player.setProperty("sub-bold", prefs.getString("sub-bold", "no") ?: "no")
            player.setProperty("speed", prefs.getString("speed", "1.0") ?: "1.0")
            player.setProperty("video-aspect-override", prefs.getString("video-aspect-override", "no") ?: "no")
            val audioMode = prefs.getString("audio-channel", "auto") ?: "auto"
            if (audioMode == "stereo") player.setProperty("audio-channels", "stereo")
            else if (audioMode == "original") player.setProperty("audio-channels", "auto")
            // 切歌重置：新 player 默认无 AB 循环、无文件循环、视频轨道自动
            player.setProperty("ab-loop-a", "no")
            player.setProperty("ab-loop-b", "no")
            player.setProperty("loop-file", "no")
            player.setProperty("vid", "auto")
            // 滤镜链按当前状态拼一遍（锐化/音效是持久偏好，切歌也要重新挂上；翻转是 remember(uri)，此时为关）
            applyVideoFilters()
            applyAudioFilters()
        }
        onDispose { onBackgroundAudioChanged(false); saveHistory(); player.release() }
    }

    // 同名字幕自动加载：切到新视频后，在后台扫已设的字幕文件夹，找到同名的就自动加载（只加载一个；中途手动关掉不会再加回来）
    LaunchedEffect(uri) {
        if (!readSubtitleAutoLoad(context)) return@LaunchedEffect
        val folders = readSubtitleFolderUris(context)
        if (folders.isEmpty()) return@LaunchedEffect
        delay(1200)
        if (externalSubtitleName.isNotBlank()) return@LaunchedEffect
        val match = withContext(Dispatchers.IO) {
            findBestSubtitleMatch(listSubtitleFiles(context, folders), videoBaseName)
        }
        if (match == null) return@LaunchedEffect
        if (externalSubtitleName.isNotBlank()) return@LaunchedEffect
        loadExternalSubtitle(match.uri, match.name, silent = true)
    }

    // 选字幕窗口打开时（或切歌后）列出已设文件夹里的全部字幕，同名排前面
    LaunchedEffect(subtitleFilePickerMode, uri) {
        if (!subtitleFilePickerMode) { subtitleFiles = null; return@LaunchedEffect }
        subtitleFiles = withContext(Dispatchers.IO) {
            sortSubtitleFiles(listSubtitleFiles(context, readSubtitleFolderUris(context)), videoBaseName)
        }
    }

    // 切歌（uri 变化）不重置屏幕方向：只在彻底退出播放器时才恢复系统方向
    DisposableEffect(Unit) {
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    LaunchedEffect(ready, surfaceReady, uri) {
        if (ready && surfaceReady && !mediaLoadStarted) {
            mediaLoadStarted = true
            player.play(uri)
        }
        if (ready && surfaceReady) {
            // 断点续播：优先用 MainActivity 传进来的历史项 position，其次才是本机 recent 单条
            val resumeAtSec = if (resumePositionMs > 0L) {
                resumePositionMs / 1000f
            } else {
                val recent = context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE)
                if (recent.getString("uri", null) == uri) recent.getFloat("position", 0f) else 0f
            }
            if (resumeAtSec > 5f) {
                delay(900)
                player.seekTo(resumeAtSec.toDouble())
            }
        }
        var lastPersistMs = 0L
        var lastReportedAspect = 0f
        var tick = 0
        while (initState == 1) {
            val d = player.duration()
            val p = player.timePosition()
            if (d > 0.0) duration = d.toFloat()
            if (p >= 0.0) {
                position = p.toFloat().coerceAtMost(duration)
                // 播放进度每 5 秒落盘一次，不再每秒写 SharedPreferences
                val now = System.currentTimeMillis()
                if (now - lastPersistMs >= 5000L) {
                    lastPersistMs = now
                    context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE).edit()
                        .putString("uri", uri).putString("name", displayName).putFloat("position", p.toFloat())
                        .putFloat("duration", if (d > 0.0) d.toFloat() else duration).apply()
                }
            }
            // aspect 决定画面尺寸与 PiP 比例，必须每轮读（变化时才回调出去）；
            // 其余数值属性只在信息面板打开时读
            val aspect = player.videoAspect()
            if (aspect.isFinite() && aspect in 0.42..2.39) {
                videoAspect = aspect.toFloat()
                if (aspect.toFloat() != lastReportedAspect) {
                    lastReportedAspect = aspect.toFloat()
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        onVideoAspectChanged(android.util.Rational((aspect * 1000).toInt(), 1000))
                    }
                }
            }
            if (infoPanelVisible) {
                val width = player.numericProperty("width")
                val height = player.numericProperty("height")
                val fps = player.numericProperty("container-fps")
                val bitrate = player.numericProperty("video-bitrate")
                val codec = player.stringProperty("video-codec")
                if (width > 0.0) videoWidth = width.toInt()
                if (height > 0.0) videoHeight = height.toInt()
                if (fps > 0.0) videoFps = fps.toFloat()
                if (bitrate > 0.0) videoBitrate = bitrate.toLong()
                if (codec.isNotBlank()) videoCodec = codec
            }
            // 轨道列表变化很慢：每 5 秒查一次，且仅在内容变化时才更新状态
            tick++
            if (tick % 5 == 1) {
                val fresh = player.tracks()
                if (fresh != tracks) tracks = fresh
            }
            if (abStart >= 0f && abEnd > abStart && position >= abEnd) player.seekTo(abStart.toDouble())
            // 定时倒计时显示：每秒刷新剩余秒数
            if (timerActive && timerEndMs > 0L) {
                timerRemainingSec = ((timerEndMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L).toInt()
            }
            delay(1000)
        }
    }

    LaunchedEffect(controlsVisible, playing, infoPanelVisible, moreExpanded) {
        if (controlsVisible && playing && !infoPanelVisible && !moreExpanded) {
            delay(4500)
            controlsVisible = false
        }
    }
    // 更多一排展开后 5 秒自动收回；点进定时子项后重新计时
    LaunchedEffect(moreExpanded, moreSub) {
        if (moreExpanded) {
            delay(5000)
            moreExpanded = false
            moreSub = null
        }
    }
    // 更多面板展开时按返回先收起面板，不直接退出播放器
    BackHandler(enabled = moreExpanded) { moreExpanded = false; moreSub = null }

    LaunchedEffect(uri) {
        fileSize = runCatching {
            context.contentResolver.query(android.net.Uri.parse(uri), arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    LaunchedEffect(timerActive, timerMinutes) { if (timerActive && timerMinutes > 0) { delay(timerMinutes * 60_000L); player.setPaused(true); playing = false; timerActive = false; timerMinutes = 0; timerEndMs = 0L; timerRemainingSec = 0 } }

    // 切歌回到适应比例（新视频的 keepaspect/override 由初始化恢复默认）
    LaunchedEffect(uri) { aspectMode = 0 }
    LaunchedEffect(backgroundAudio) { onBackgroundAudioChanged(backgroundAudio) }

    // 手势层挂在最外层全屏容器上（原来挂在视频 Surface 上，黑边区域收不到手势）。
    // 两个 pointerInput 的顺序有讲究：拖拽在链上位于点按内侧，主流程（Main）先跑到拖拽，
    // 此时 down 是否被消费只反映子控件（按钮/进度条）；点按随后才消费 down。
    // 所以拖拽层用 down.isConsumed 判断手势是否落在子控件上，落在控件上就让给控件。
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).clipToBounds()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { controlsVisible = !controlsVisible },
                    onDoubleTap = {
                        playing = !playing
                        player.setPaused(!playing)
                    }
                )
            }
            .pointerInput(uri, leftHanded) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 手势起点落在子控件（按钮/进度条）上：down 已被子控件消费，
                    // 本次手势归子控件，拖拽层不跟踪（否则拖进度条会同时触发手势快进/音量）。
                    // 空白区与黑边的 down 一定未被消费，判定逻辑与原来完全一致。
                    if (down.isConsumed) return@awaitEachGesture
                    // 上下边缘留空：从顶部往下滑呼出状态栏、从底部往上滑呼出导航栏时，
                    // 起点落在边缘条带里的拖拽不跟踪、不消费，交给系统处理，
                    // 避免同时触发亮度/音量（竖滑）或快进（横滑）。
                    val edgeMarginPx = with(density) { 48.dp.toPx() }
                    if (down.position.y < edgeMarginPx || down.position.y > size.height - edgeMarginPx) return@awaitEachGesture
                    var last = down.position
                    var total = Offset.Zero
                    var mode = 0
                    var multi = false
                    var previousDistance = 0f
                    var previousCentroid = Offset.Zero
                    var initialBrightness = brightness
                    var initialVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    var localZoom = videoZoom
                    var localPanX = videoPanX
                    var localPanY = videoPanY
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            multi = true
                            mode = 3
                            val a = pressed[0].position
                            val b = pressed[1].position
                            val centroid = (a + b) / 2f
                            val distance = (a - b).getDistance().coerceAtLeast(1f)
                            if (previousDistance > 0f) {
                                val factor = distance / previousDistance
                                localZoom = (localZoom + kotlin.math.ln(factor.toDouble()).div(kotlin.math.ln(2.0)).toFloat()).coerceIn(-1f, 2f)
                                localPanX = (localPanX + (centroid.x - previousCentroid.x) / size.width * 2f).coerceIn(-1f, 1f)
                                localPanY = (localPanY + (centroid.y - previousCentroid.y) / size.height * 2f).coerceIn(-1f, 1f)
                                player.setProperty("video-zoom", localZoom.toString())
                                player.setProperty("video-pan-x", localPanX.toString())
                                player.setProperty("video-pan-y", localPanY.toString())
                            }
                            previousDistance = distance
                            previousCentroid = centroid
                            pressed.forEach { it.consume() }
                        } else if (pressed.size == 1 && !multi) {
                            val change = pressed[0]
                            val delta = change.position - last
                            total += delta
                            if (mode == 0 && total.getDistance() > viewConfiguration.touchSlop) {
                                // 子控件（如底部进度条）已先消费了这次移动：它在主流程里比手势层先收到事件。
                                // 放弃本次手势，避免拖进度条时同时触发手势快进/音量。
                                if (change.isConsumed) return@awaitEachGesture
                                mode = if (kotlin.math.abs(total.x) >= kotlin.math.abs(total.y)) 1 else 2
                            }
                            if (mode == 1) {
                                dragOffset += delta.x / size.width * 60f
                                seekPreview = (latestPosition + dragOffset).coerceIn(0f, latestDuration)
                                gestureHint = if (dragOffset >= 0f) "快进 ${formatTime(seekPreview)}" else "快退 ${formatTime(seekPreview)}"
                                change.consume()
                            } else if (mode == 2) {
                                val leftSide = down.position.x < size.width / 2f
                                if (leftSide xor leftHanded) {
                                    brightness = (initialBrightness - total.y / size.height).coerceIn(0.02f, 1f)
                                    activity?.window?.let { window ->
                                        val attrs = window.attributes
                                        attrs.screenBrightness = brightness
                                        window.attributes = attrs
                                    }
                                    gestureHint = "☀ ${(brightness * 100).toInt()}%"
                                } else {
                                    val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                    val next = (initialVolume - total.y / size.height * maxVolume * 1.5f).toInt().coerceIn(0, maxVolume)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                    gestureHint = "🔊 ${(next * 100f / maxVolume.coerceAtLeast(1)).toInt()}%"
                                }
                                change.consume()
                            }
                            last = change.position
                        }
                    } while (event.changes.any { it.pressed })
                    if (!multi && mode == 1 && dragOffset != 0f) {
                        player.seekTo((latestPosition + dragOffset).coerceIn(0f, latestDuration).toDouble())
                        dragOffset = 0f
                        seekPreview = -1f
                        gestureHint = ""
                    }
                    if (multi) {
                        videoZoom = localZoom
                        videoPanX = localPanX
                        videoPanY = localPanY
                    }
                }
            }
    ) {
        val containerAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 16f / 9f
        val fittedWidth = if (containerAspect > videoAspect) maxHeight * videoAspect else maxWidth
        val fittedHeight = if (containerAspect > videoAspect) maxHeight else maxWidth / videoAspect
        // Round-2 画面比例循环：0=适应（黑边），1=拉伸填满，2=裁剪填满（超出的部分由外层 clipToBounds 裁掉），3=100% 原分辨率（视频像素 1:1，超出的部分裁掉）
        // 注意：BoxWithConstraintsScope 里没有 density，要用 LocalDensity.current
        val localDensity = LocalDensity.current
        val nativeWidthDp = if (videoWidth > 0) (videoWidth / localDensity.density).dp else fittedWidth
        val nativeHeightDp = if (videoHeight > 0) (videoHeight / localDensity.density).dp else fittedHeight
        val videoBoxWidth = when (aspectMode) {
            1 -> maxWidth
            2 -> if (containerAspect > videoAspect) maxWidth else maxHeight * videoAspect
            3 -> nativeWidthDp
            else -> fittedWidth
        }
        val videoBoxHeight = when (aspectMode) {
            1 -> maxHeight
            2 -> if (containerAspect > videoAspect) maxWidth / videoAspect else maxHeight
            3 -> nativeHeightDp
            else -> fittedHeight
        }
        key(uri) { AndroidView(
            modifier = Modifier.size(videoBoxWidth, videoBoxHeight).align(Alignment.Center),
            factory = { ctx ->
                SurfaceView(ctx).also { view ->
                    view.holder.addCallback(object : SurfaceHolder.Callback {
                        private var lastWidth = 0
                        private var lastHeight = 0

                        override fun surfaceCreated(holder: SurfaceHolder) {
                            surfaceReady = true
                            lastWidth = holder.surfaceFrame.width()
                            lastHeight = holder.surfaceFrame.height()
                            if (holder.surface.isValid) {
                                player.setSurface(holder.surface)
                            }
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            if (width <= 0 || height <= 0 || !holder.surface.isValid) return

                            // SurfaceView may keep the same Surface across an orientation change.
                            // Rebind it when its buffer dimensions change so libmpv refreshes
                            // the Android native window / GPU output size.
                            if (width != lastWidth || height != lastHeight) {
                                lastWidth = width
                                lastHeight = height
                                player.setSurface(holder.surface)
                            }
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            surfaceReady = false
                            lastWidth = 0
                            lastHeight = 0
                            player.setSurface(null)
                        }
                    })
                }
            }
        ) }

        if (gestureHint.isNotBlank()) {
            Column(
                Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.68f), RoundedCornerShape(18.dp)).padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(gestureHint, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                if (seekPreview >= 0f) {
                    Spacer(Modifier.height(10.dp))
                    Slider(value = if (duration > 0f) seekPreview.coerceIn(0f, duration) else 0f,
                        onValueChange = {}, valueRange = 0f..(duration.takeIf { it > 0f } ?: 1f),
                        modifier = Modifier.width(220.dp))
                    Text("${formatTime(seekPreview)} / ${formatTime(duration)}", color = Color.White, fontSize = 12.sp)
                }
            }
        }

        if (controlsVisible && !pipMode) {
            // Floating, glass-style controls inspired by the supplied reference.
            Box(Modifier.fillMaxSize()) {
                // 左上：平时三颗按钮（倍速/旋转/更多）；点 › 就在同一排展开成一排图标+文字选项（横竖屏一样，像参考图那排），5 秒后自动收回
                val topRowScroll = rememberScrollState()
                Row(
                    Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 86.dp).fillMaxWidth().horizontalScroll(topRowScroll),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    if (!moreExpanded) {
                        FloatingPlayerButton("${speedLabel.removeSuffix(".0")}×", "倍速") { activeTool = "倍速" }
                        FloatingPlayerButton("▱", "旋转") {
                            landscape = !landscape
                            activity?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        }
                        FloatingPlayerButton("›", "更多") { moreExpanded = true }
                    } else {
                        TopRowItem("‹", "收起", "") { moreExpanded = false; moreSub = null }
                        when (moreSub) {
                            "定时" -> {
                                TopRowItem("‹", "返回", "") { moreSub = null }
                                listOf(5, 10, 15, 30, 45, 60, 90).forEach { mins ->
                                    TopRowItem("◷", "$mins 分钟后停止", "") {
                                        timerMinutes = mins; timerActive = true
                                        timerEndMs = System.currentTimeMillis() + mins * 60_000L
                                        timerRemainingSec = mins * 60
                                        moreSub = null
                                    }
                                }
                                TopRowItem("✕", "取消定时", "") {
                                    timerActive = false; timerMinutes = 0; timerEndMs = 0L; timerRemainingSec = 0; moreSub = null
                                }
                            }
                            else -> {
                                TopRowItem("${speedLabel.removeSuffix(".0")}×", "速度", "") { activeTool = "倍速" }
                                TopRowItem("↻", "循环", if (loopEnabled) "开" else "关") {
                                    loopEnabled = !loopEnabled
                                    player.setProperty("loop-file", if (loopEnabled) "inf" else "no")
                                }
                                TopRowItem("◷", "定时", if (timerActive) "还剩 ${timerRemainingSec / 60} 分钟" else "未设置") {
                                    moreSub = if (moreSub == "定时") null else "定时"
                                }
                                TopRowItem("A⇄B", "AB重复", if (abEnd >= 0f) "已启用" else if (abStart >= 0f) "A 点已设" else "未设置") {
                                    when {
                                        abEnd >= 0f -> {
                                            abStart = -1f; abEnd = -1f
                                            player.setProperty("ab-loop-a", "no")
                                            player.setProperty("ab-loop-b", "no")
                                            gestureHint = "AB循环已取消"
                                        }
                                        abStart >= 0f -> {
                                            abEnd = position.coerceAtLeast(abStart + 0.5f)
                                            player.setProperty("ab-loop-a", abStart.toString())
                                            player.setProperty("ab-loop-b", abEnd.toString())
                                            gestureHint = "AB循环已启用"
                                        }
                                        else -> { abStart = position; gestureHint = "A点已设" }
                                    }
                                }
                                TopRowItem("▣", "截屏", "") { takeScreenshot() }
                                TopRowItem("♪", "后台播放", if (backgroundAudio) "开" else "关") {
                                    backgroundAudio = !backgroundAudio
                                    player.setProperty("vid", if (backgroundAudio) "no" else "auto")
                                }
                                TopRowItem("▱", "旋转屏幕", if (landscape) "横屏" else "竖屏") {
                                    landscape = !landscape
                                    activity?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                }
                                TopRowItem("⇄", "切换左右手势", if (leftHanded) "左手" else "右手") { leftHanded = !leftHanded }
                                TopRowItem("◁▷", "左右翻转", if (flipH) "开" else "关") { flipH = !flipH; applyVideoFilters() }
                                TopRowItem("△▽", "上下翻转", if (flipV) "开" else "关") { flipV = !flipV; applyVideoFilters() }
                            }
                        }
                    }
                }

                Row(
                    Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FloatingPlayerButton("ⓘ", "视频信息") { infoPanelVisible = !infoPanelVisible; controlsVisible = true }
                    FloatingPlayerButton("◐", "画面") { pictureSettingsVisible = true; controlsVisible = true }
                    FloatingPlayerButton("♫", "声音") { activeTool = "声音" }
                    FloatingPlayerButton("▤", "字幕") { subtitleSettingsVisible = true; controlsVisible = true }
                }


                if (initState == 2) {
                    Text("libmpv 初始化失败，请检查运行日志", color = Color.White,
                        modifier = Modifier.align(Alignment.Center).padding(12.dp))
                } else if (initState == 0) {
                    Text("初始化中…", color = Color.White,
                        modifier = Modifier.align(Alignment.Center).padding(12.dp))
                }

                if (eofNotice) {
                    Text("播放已结束", color = Color.White,
                        modifier = Modifier.align(Alignment.Center).padding(12.dp))
                }

                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    // 播放控制（上一曲/播放暂停/下一曲）在时间线上方
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val queueIndex = queue.indexOf(uri)
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            Text("◀|", color = Color.White, fontSize = 25.sp,
                                modifier = Modifier.clickable(enabled = queueIndex > 0) { onSelectMedia(queue[queueIndex - 1]) }.padding(12.dp))
                        }
                        Box(Modifier.size(62.dp).background(Color.Black.copy(alpha = .38f), CircleShape)
                            .clickable { playing = !playing; player.setPaused(!playing) }, contentAlignment = Alignment.Center) {
                            Text(if (playing) "Ⅱ" else "▶", color = Color.White, fontSize = 29.sp)
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            Text("|▶", color = Color.White, fontSize = 25.sp,
                                modifier = Modifier.clickable(enabled = queueIndex >= 0 && queueIndex < queue.lastIndex) { onSelectMedia(queue[queueIndex + 1]) }.padding(12.dp))
                        }
                    }
                    // 时间条缩短：时间放两头，进度条夹中间
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(formatTime(position), color = Color.White, fontSize = 13.sp)
                        // Round-2 细线进度条：Slider 只保留 28dp 触摸与拖动行为，轨道与滑块透明，细线另画
                        Box(Modifier.weight(1f).height(28.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .42f)))
                            val progressFrac = if (duration > 0f) (position / duration).coerceIn(0f, 1f) else 0f
                            Box(Modifier.fillMaxWidth().height(3.dp), contentAlignment = Alignment.CenterStart) {
                                Box(Modifier.fillMaxWidth(progressFrac).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF83DCCB))) {
                                    Box(Modifier.size(4.dp, 14.dp).align(Alignment.CenterEnd).background(Color(0xFF83DCCB), RoundedCornerShape(2.dp)))
                                }
                            }
                            Slider(
                                value = if (duration > 0f) position.coerceIn(0f, duration) else 0f,
                                onValueChange = { position = it },
                                onValueChangeFinished = { player.seekTo(position.toDouble()) },
                                valueRange = 0f..(duration.takeIf { it > 0f } ?: 1f),
                                enabled = ready && duration > 0f,
                                modifier = Modifier.fillMaxSize(),
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.Transparent,
                                    activeTrackColor = Color.Transparent,
                                    inactiveTrackColor = Color.Transparent
                                )
                            )
                        }
                        Text("-${formatTime((duration - position).coerceAtLeast(0f))}", color = Color.White, fontSize = 13.sp)
                    }
                }

                Row(
                    Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 104.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FloatingPlayerButton(listOf("适应", "拉伸", "裁剪", "100%")[aspectMode], "画面比例") {
                        aspectMode = (aspectMode + 1) % 4
                        when (aspectMode) {
                            1 -> { player.setProperty("keepaspect", "no"); player.setProperty("video-aspect-override", "no") }
                            2 -> { player.setProperty("keepaspect", "yes"); player.setProperty("video-aspect-override", String.format(java.util.Locale.US, "%.4f", containerAspect)) }
                            3 -> {
                                val w = player.numericProperty("width")
                                val h = player.numericProperty("height")
                                if (w > 0.0) videoWidth = w.toInt()
                                if (h > 0.0) videoHeight = h.toInt()
                                player.setProperty("video-zoom", "0"); videoZoom = 0f
                                player.setProperty("keepaspect", "yes"); player.setProperty("video-aspect-override", "no")
                            }
                            else -> { player.setProperty("keepaspect", "yes"); player.setProperty("video-aspect-override", playerPrefs.getString("video-aspect-override", "no") ?: "no") }
                        }
                        gestureHint = "画面比例：${listOf("适应", "拉伸", "裁剪", "100%")[aspectMode]}"
                    }
                    FloatingPlayerButton("▣", "画中画") { if (android.os.Build.VERSION.SDK_INT >= 26) activity?.let { it.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().setAspectRatio(pipAspectRatio).build()) } }
                }

                Text("‹", color = Color.White, fontSize = 31.sp,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp).clickable { onBack() })
                Text(displayName, color = Color.White, fontSize = 14.sp, maxLines = 1,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 54.dp, end = 190.dp, top = 20.dp))
            }
        }
    }

    if (infoPanelVisible && !pipMode) {
        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.CenterStart)
                .padding(start = 10.dp, top = 58.dp, bottom = 92.dp)
                .widthIn(max = 320.dp)
                .fillMaxWidth(0.78f)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xE8172232))
                .padding(horizontal = 11.dp, vertical = 9.dp)
                .verticalScroll(androidx.compose.foundation.rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ⓘ  视频信息", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("×", color = Color.White, fontSize = 26.sp, modifier = Modifier.clickable { infoPanelVisible = false }.padding(horizontal = 8.dp))
            }
            HorizontalDivider(color = Color.White.copy(alpha = .18f))
            Text(displayName, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
            PlayerInfoRow("媒体类型", mediaMime.ifBlank { "未知" })
            PlayerInfoRow("视频编码", videoCodec.ifBlank { "读取中 / 不可用" })
            PlayerInfoRow("视频分辨率", if (videoWidth > 0 && videoHeight > 0) "${videoWidth} × ${videoHeight}" else "读取中 / 不可用")
            PlayerInfoRow("画面比例", String.format(java.util.Locale.US, "%.2f:1", videoAspect))
            PlayerInfoRow("帧率", if (videoFps > 0f) String.format(java.util.Locale.US, "%.3f fps", videoFps) else "读取中 / 不可用")
            PlayerInfoRow("视频码率", if (videoBitrate > 0L) formatBitrate(videoBitrate) else "读取中 / 不可用")
            PlayerInfoRow("文件大小", if (fileSize >= 0L) formatFileSize(fileSize) else "未知")
            PlayerInfoRow("总时长", formatTime(duration))
            PlayerInfoRow("当前进度", "${formatTime(position)} / ${formatTime(duration)}")
            HorizontalDivider(color = Color.White.copy(alpha = .14f))
            Text("轨道信息", color = PlayerAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            val audioTracks = tracks.filter { it.type == "audio" }
            val subtitleTracks = tracks.filter { it.type == "sub" }
            PlayerInfoRow("音频轨道", if (audioTracks.isEmpty()) "无 / 读取中" else "${audioTracks.size} 条 · " + (audioTracks.firstOrNull { it.selected }?.let { it.title.ifBlank { it.language.ifBlank { "音轨 ${it.id}" } } } ?: "未选择"))
            PlayerInfoRow("字幕轨道", if (subtitleTracks.isEmpty()) "无 / 读取中" else "${subtitleTracks.size} 条 · " + (subtitleTracks.firstOrNull { it.selected }?.let { it.title.ifBlank { it.language.ifBlank { "字幕 ${it.id}" } } } ?: "未启用"))
            val decoder = context.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE).getString("hwdec", "auto-safe") ?: "auto-safe"
            val decoderLabel = if (displayName.substringAfterLast('.', "").lowercase() in listOf("mkv", "webm")) "软件解码（容器兼容策略）" else when (decoder) { "no" -> "软件解码"; "auto" -> "自动硬件解码"; "auto-safe" -> "安全自动解码"; else -> decoder }
            PlayerInfoRow("解码偏好", decoderLabel)
        }
        }
    }

    if (subtitleSettingsVisible && !pipMode) {
        SideDialog(
            title = if (subtitleFilePickerMode) "选择字幕文件" else "字幕设置",
            isLandscape = isLandscape,
            onDismiss = { subtitleSettingsVisible = false; subtitleFilePickerMode = false }
        ) {
            if (subtitleFilePickerMode) {
                // 选字幕文件页：已设文件夹里的全部字幕，同名排前面
                Row(Modifier.fillMaxWidth().clickable { subtitleFilePickerMode = false }.padding(vertical = 8.dp)) { Text("‹ 返回字幕设置", color = PlayerAccent) }
                val files = subtitleFiles
                if (subtitleFolderUris.isEmpty()) {
                    Text("还没有设置字幕文件夹", color = Color.White)
                    Text("去设置 > 列表 > 字幕文件夹添加，之后这里会列出文件夹里的字幕。", color = PlayerMuted, fontSize = 12.sp, lineHeight = 17.sp)
                } else if (files == null) {
                    Text("正在查找字幕…", color = PlayerMuted)
                } else if (files.isEmpty()) {
                    Text("这些文件夹里没有找到字幕文件", color = Color.White)
                    Text("只认 .srt/.ass/.ssa/.vtt/.sub/.smi，换个文件夹试试。", color = PlayerMuted, fontSize = 12.sp, lineHeight = 17.sp)
                } else {
                    files.forEach { file ->
                        Row(Modifier.fillMaxWidth().clickable { loadExternalSubtitle(file.uri, file.name); subtitleFilePickerMode = false }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(file.name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(file.folder, color = PlayerMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = .06f))
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { subtitleFolderPicker.launch(null) }.padding(vertical = 8.dp)) { Text("＋ 添加文件夹", color = PlayerAccent) }
                Row(Modifier.fillMaxWidth().clickable { subtitleTargetUri = uri; subtitlePicker.launch(arrayOf("application/x-subrip", "text/vtt", "text/plain", "application/octet-stream", "application/x-ass", "application/x-ssa")) }.padding(vertical = 8.dp)) { Text("用系统选择器", color = Color.White) }
            } else {
                    Text("字幕来源", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().clickable { subtitleFilePickerMode = true }.padding(vertical = 8.dp)) { Text("＋ 添加外部字幕文件", color = Color.White) }
                    if (externalSubtitleName.isNotBlank()) Text("已加载：$externalSubtitleName", color = PlayerMuted, fontSize = 11.sp)
                    Row(Modifier.fillMaxWidth().clickable { player.setProperty("sid", "auto") }.padding(vertical = 6.dp)) { Text("自动选择内置字幕", color = Color.White) }
                    Row(Modifier.fillMaxWidth().clickable { player.setProperty("sid", "no") }.padding(vertical = 6.dp)) { Text("关闭字幕", color = Color.White) }
                    tracks.filter { it.type == "sub" }.forEach { track ->
                        Row(Modifier.fillMaxWidth().clickable { player.setProperty("sid", track.id) }.padding(vertical = 6.dp)) {
                            Text((track.title.ifBlank { track.language.ifBlank { "字幕轨道 ${track.id}" } }) + if (track.selected) " ✓" else "", color = if (track.selected) PlayerAccent else Color.White)
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = .15f))
                    Text("字幕同步", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Text("时间偏移：${"%.1f".format(subtitleDelay)} 秒", color = Color.White)
                    // 步进按钮各占 1/6 宽、字号 13sp、内边距 2dp：一行放得下，不再折行
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf(-1f, -0.5f, -0.1f, 0.1f, 0.5f, 1f).forEach { delta ->
                            TextButton(onClick = { subtitleDelay = (subtitleDelay + delta).coerceIn(-30f, 30f); player.setProperty("sub-delay", subtitleDelay.toString()); playerPrefs.edit().putString("sub-delay", subtitleDelay.toString()).apply() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp)) { Text(if (delta > 0) "+$delta" else "$delta", fontSize = 13.sp, maxLines = 1) }
                        }
                    }
                    TextButton(onClick = { subtitleDelay = 0f; player.setProperty("sub-delay", "0"); playerPrefs.edit().putString("sub-delay", "0").apply() }) { Text("重置同步") }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = .15f))
                    Text("字幕外观", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Text("字体大小：${"%.1f".format(subtitleScale)}×", color = Color.White)
                    Slider(value = subtitleScale, onValueChange = { subtitleScale = it; player.setProperty("sub-scale", it.toString()) }, valueRange = 0.5f..2.5f, onValueChangeFinished = { playerPrefs.edit().putString("sub-scale", subtitleScale.toString()).apply() })
                    Text("垂直位置：${subtitlePosition.toInt()}%", color = Color.White)
                    Slider(value = subtitlePosition, onValueChange = { subtitlePosition = it; player.setProperty("sub-pos", it.toInt().toString()) }, valueRange = 0f..100f, onValueChangeFinished = { playerPrefs.edit().putString("sub-pos", subtitlePosition.toInt().toString()).apply() })
                    Text("描边粗细：${"%.1f".format(subtitleBorder)}", color = Color.White)
                    Slider(value = subtitleBorder, onValueChange = { subtitleBorder = it; player.setProperty("sub-border-size", it.toString()) }, valueRange = 0f..6f, onValueChangeFinished = { playerPrefs.edit().putString("sub-border-size", subtitleBorder.toString()).apply() })
                    listOf("#FFFFFF" to "白色", "#FFFF00" to "黄色", "#00FF00" to "绿色", "#00BFFF" to "蓝色").forEach { (value, label) ->
                        Row(Modifier.fillMaxWidth().clickable { subtitleColor = value; player.setProperty("sub-color", value); playerPrefs.edit().putString("sub-color", value).apply() }.padding(vertical = 6.dp)) { Text("●  $label", color = if (subtitleColor == value) PlayerAccent else Color.White) }
                    }
                    Row(Modifier.fillMaxWidth().clickable { subtitleBold = !subtitleBold; player.setProperty("sub-bold", if (subtitleBold) "yes" else "no"); playerPrefs.edit().putString("sub-bold", if (subtitleBold) "yes" else "no").apply() }.padding(vertical = 8.dp)) { Text(if (subtitleBold) "✓ 粗体字幕" else "□ 粗体字幕", color = Color.White) }
                    TextButton(onClick = {
                        subtitleScale=1f; subtitleDelay=0f; subtitlePosition=100f; subtitleBorder=2f; subtitleBold=false; subtitleColor="#FFFFFF"
                        player.setProperty("sub-scale","1"); player.setProperty("sub-delay","0"); player.setProperty("sub-pos","100"); player.setProperty("sub-border-size","2"); player.setProperty("sub-color","#FFFFFF"); player.setProperty("sub-border-color","#000000"); player.setProperty("sub-bold","no")
                        playerPrefs.edit().putString("sub-scale","1").putString("sub-delay","0").putString("sub-pos","100").putString("sub-border-size","2").putString("sub-color","#FFFFFF").putString("sub-border-color","#000000").putString("sub-bold","no").apply()
                    }) { Text("恢复默认字幕样式") }
            }
        }
    }

    if (pictureSettingsVisible && !pipMode) {
        SideDialog(
            title = "画面设置",
            isLandscape = isLandscape,
            onDismiss = { pictureSettingsVisible = false }
        ) {
                    Text("画面调整", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Text("亮度：${picBrightness.toInt()}", color = Color.White)
                    Slider(value = picBrightness, onValueChange = { picBrightness = it; player.setProperty("brightness", it.toInt().toString()) }, valueRange = -100f..100f, onValueChangeFinished = { playerPrefs.edit().putString("brightness", picBrightness.toInt().toString()).apply() })
                    Text("对比度：${picContrast.toInt()}", color = Color.White)
                    Slider(value = picContrast, onValueChange = { picContrast = it; player.setProperty("contrast", it.toInt().toString()) }, valueRange = -100f..100f, onValueChangeFinished = { playerPrefs.edit().putString("contrast", picContrast.toInt().toString()).apply() })
                    Text("饱和度：${picSaturation.toInt()}", color = Color.White)
                    Slider(value = picSaturation, onValueChange = { picSaturation = it; player.setProperty("saturation", it.toInt().toString()) }, valueRange = -100f..100f, onValueChangeFinished = { playerPrefs.edit().putString("saturation", picSaturation.toInt().toString()).apply() })
                    Text("伽马：${picGamma.toInt()}", color = Color.White)
                    Slider(value = picGamma, onValueChange = { picGamma = it; player.setProperty("gamma", it.toInt().toString()) }, valueRange = -100f..100f, onValueChangeFinished = { playerPrefs.edit().putString("gamma", picGamma.toInt().toString()).apply() })
                    Text("色调：${picHue.toInt()}", color = Color.White)
                    Slider(value = picHue, onValueChange = { picHue = it; player.setProperty("hue", it.toInt().toString()) }, valueRange = -100f..100f, onValueChangeFinished = { playerPrefs.edit().putString("hue", picHue.toInt().toString()).apply() })
                    Text("铺满：${"%.2f".format(picPanscan)}", color = Color.White)
                    Slider(value = picPanscan, onValueChange = { picPanscan = it; player.setProperty("panscan", it.toString()) }, valueRange = 0f..1f, onValueChangeFinished = { playerPrefs.edit().putString("panscan", picPanscan.toString()).apply() })
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = .15f))
                    Text("旋转", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(0, 90, 180, 270).forEach { deg ->
                            TextButton(onClick = { videoRotate = deg; player.setProperty("video-rotate", deg.toString()); playerPrefs.edit().putString("video-rotate", deg.toString()).apply() }) { Text("${deg}°", color = if (videoRotate == deg) PlayerAccent else Color.White) }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = .15f))
                    Text("其他", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().clickable { deinterlaceOn = !deinterlaceOn; player.setProperty("deinterlace", if (deinterlaceOn) "yes" else "no"); playerPrefs.edit().putString("deinterlace", if (deinterlaceOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (deinterlaceOn) "✓ 去隔行" else "□ 去隔行", color = Color.White) }
                    Row(Modifier.fillMaxWidth().clickable { debandOn = !debandOn; player.setProperty("deband", if (debandOn) "yes" else "no"); playerPrefs.edit().putString("deband", if (debandOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (debandOn) "✓ 去色带" else "□ 去色带", color = Color.White) }
                    Text("锐化：${"%.1f".format(sharpness)}", color = Color.White)
                    Slider(value = sharpness, onValueChange = { sharpness = it; applyVideoFilters() }, valueRange = 0f..1.5f, onValueChangeFinished = { playerPrefs.edit().putString("sharpness", sharpness.toString()).apply() })
                    TextButton(onClick = {
                        picBrightness = 0f; picContrast = 0f; picSaturation = 0f; picGamma = 0f; picHue = 0f; picPanscan = 0f; videoRotate = 0; deinterlaceOn = false; debandOn = false; sharpness = 0f
                        player.setProperty("brightness", "0"); player.setProperty("contrast", "0"); player.setProperty("saturation", "0"); player.setProperty("gamma", "0"); player.setProperty("hue", "0"); player.setProperty("panscan", "0"); player.setProperty("video-rotate", "0"); player.setProperty("deinterlace", "no"); player.setProperty("deband", "no")
                        applyVideoFilters()
                        playerPrefs.edit().putString("brightness", "0").putString("contrast", "0").putString("saturation", "0").putString("gamma", "0").putString("hue", "0").putString("panscan", "0").putString("video-rotate", "0").putString("deinterlace", "no").putString("deband", "no").putString("sharpness", "0").apply()
                    }) { Text("恢复默认画面") }
        }
    }

    if (!pipMode) activeTool?.let { tool ->
        val available = if (tool == "字幕") tracks.filter { it.type == "sub" } else tracks.filter { it.type == "audio" }
        val options = when (tool) {
            "倍速" -> listOf("0.5×" to "0.5", "0.75×" to "0.75", "1.0×" to "1.0", "1.25×" to "1.25", "1.5×" to "1.5", "2.0×" to "2.0", "3.0×" to "3.0")
            else -> emptyList()
        }
        SideDialog(
            title = tool,
            isLandscape = isLandscape,
            confirmText = "关闭",
            onDismiss = { activeTool = null }
        ) {
                    if (tool == "字幕" || tool == "声音") {
                        val property = if (tool == "字幕") "sid" else "aid"
                        Row(Modifier.fillMaxWidth().clickable {
                            // “自动选择音轨”必须是 aid=auto；aid=no 会静音（之前误写成 no）
                            if (tool == "声音") player.setProperty("aid", "auto") else player.setProperty(property, "no")
                            activeTool = null
                        }.padding(vertical = 12.dp)) {
                            Text(if (tool == "字幕") "关闭字幕" else "自动选择音轨", color = Color.White)
                        }
                        if (tool == "声音") {
                            Text("音频声道", color = PlayerAccent, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                            listOf("自动" to "auto", "立体声" to "stereo", "原始声道" to "original").forEach { (label, mode) ->
                                Row(Modifier.fillMaxWidth().clickable {
                                    player.setProperty("audio-channels", if (mode == "original") "auto" else mode)
                                    context.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE).edit().putString("audio-channel", mode).apply()
                                }.padding(vertical = 10.dp)) {
                                    Text(label, color = Color.White)
                                }
                            }
                            Text("音轨选择", color = PlayerAccent, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                        }
                        if (available.isEmpty()) Text("当前媒体没有可用轨道", color = PlayerMuted)
                        available.forEach { track ->
                            val title = (if (track.title.isNotBlank()) track.title else track.language.ifBlank { "轨道" }) + " · #" + track.id + if (track.selected) " ✓" else ""
                            Row(Modifier.fillMaxWidth().clickable {
                                player.setProperty(property, track.id); activeTool = null
                            }.padding(vertical = 12.dp)) {
                                Text(title, color = if (track.selected) PlayerAccent else Color.White)
                            }
                        }
                        if (tool == "声音") {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = .15f))
                            Text("音量", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                            Text("音量增益：${volumeBoost.toInt()}%（手势调的是系统音量，两者相乘）", color = Color.White)
                            Slider(value = volumeBoost, onValueChange = { volumeBoost = it; player.setProperty("volume", it.toInt().toString()) }, valueRange = 100f..200f, onValueChangeFinished = { playerPrefs.edit().putString("volume-boost", volumeBoost.toInt().toString()).apply() })
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = .15f))
                            Text("音画同步", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                            Text("时间偏移：${"%.1f".format(audioDelay)} 秒", color = Color.White)
                            // 音画同步步进按钮：与字幕同步同款，一行放得下，不再折行
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                listOf(-1f, -0.5f, -0.1f, 0.1f, 0.5f, 1f).forEach { delta ->
                                    TextButton(onClick = { audioDelay = (audioDelay + delta).coerceIn(-30f, 30f); player.setProperty("audio-delay", audioDelay.toString()); playerPrefs.edit().putString("audio-delay", audioDelay.toString()).apply() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp)) { Text(if (delta > 0) "+$delta" else "$delta", fontSize = 13.sp, maxLines = 1) }
                                }
                            }
                            TextButton(onClick = { audioDelay = 0f; player.setProperty("audio-delay", "0"); playerPrefs.edit().putString("audio-delay", "0").apply() }) { Text("重置同步") }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = .15f))
                            Text("音效", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                            Row(Modifier.fillMaxWidth().clickable { dynaudnormOn = !dynaudnormOn; applyAudioFilters(); playerPrefs.edit().putString("dynaudnorm", if (dynaudnormOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (dynaudnormOn) "✓ 动态均衡" else "□ 动态均衡", color = Color.White) }
                            Row(Modifier.fillMaxWidth().clickable { extrastereoOn = !extrastereoOn; applyAudioFilters(); playerPrefs.edit().putString("extrastereo", if (extrastereoOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (extrastereoOn) "✓ 立体声扩展" else "□ 立体声扩展", color = Color.White) }
                            Row(Modifier.fillMaxWidth().clickable { earwaxOn = !earwaxOn; applyAudioFilters(); playerPrefs.edit().putString("earwax", if (earwaxOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (earwaxOn) "✓ 耳机串音" else "□ 耳机串音", color = Color.White) }
                            Text("低音：${"%.1f".format(bassGain)} dB", color = Color.White)
                            Slider(value = bassGain, onValueChange = { bassGain = it; applyAudioFilters() }, valueRange = -12f..12f, onValueChangeFinished = { playerPrefs.edit().putString("bass-gain", bassGain.toString()).apply() })
                            Text("高音：${"%.1f".format(trebleGain)} dB", color = Color.White)
                            Slider(value = trebleGain, onValueChange = { trebleGain = it; applyAudioFilters() }, valueRange = -12f..12f, onValueChangeFinished = { playerPrefs.edit().putString("treble-gain", trebleGain.toString()).apply() })
                            TextButton(onClick = {
                                volumeBoost = 100f; audioDelay = 0f; dynaudnormOn = false; extrastereoOn = false; earwaxOn = false; bassGain = 0f; trebleGain = 0f
                                player.setProperty("volume", "100"); player.setProperty("audio-delay", "0")
                                applyAudioFilters()
                                playerPrefs.edit().putString("volume-boost", "100").putString("audio-delay", "0").putString("dynaudnorm", "no").putString("extrastereo", "no").putString("earwax", "no").putString("bass-gain", "0").putString("treble-gain", "0").apply()
                            }) { Text("恢复默认声音") }
                        }
                    } else if (tool == "倍速") {
                        options.forEach { option ->
                            Row(Modifier.fillMaxWidth().clickable {
                                player.setProperty("speed", option.second)
                                speedLabel = option.second
                                playerPrefs.edit().putString("speed", option.second).apply()
                                activeTool = null
                            }.padding(vertical = 12.dp)) { Text(option.first, color = Color.White) }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().clickable {
                            player.setPaused(true); playing = false; activeTool = null
                        }.padding(vertical = 12.dp)) { Text("暂停播放", color = Color.White) }
                        Row(Modifier.fillMaxWidth().clickable {
                            player.setPaused(false); playing = true; activeTool = null
                        }.padding(vertical = 12.dp)) { Text("继续播放", color = Color.White) }
                    }
        }
    }
}

@Composable
private fun PlayerInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = PlayerMuted, fontSize = 11.sp, modifier = Modifier.weight(0.34f))
        Text(value, color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(0.66f))
    }
}

private fun formatBitrate(bitsPerSecond: Long): String {
    return if (bitsPerSecond >= 1_000_000L) String.format(java.util.Locale.US, "%.2f Mbps", bitsPerSecond / 1_000_000.0)
    else String.format(java.util.Locale.US, "%.0f kbps", bitsPerSecond / 1_000.0)
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 0L) return "未知"
    val mb = bytes / 1024.0 / 1024.0
    return if (mb >= 1024.0) String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0) else String.format(java.util.Locale.US, "%.1f MB", mb)
}

// › 展开后顶上一排用的图标+文字项（跟参考图那排一样：图标在上、文字在下，状态再下一行）
@Composable
private fun TopRowItem(icon: String, label: String, state: String, onClick: () -> Unit) {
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
private fun FloatingPlayerButton(icon: String, description: String, onClick: () -> Unit) {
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
private fun PlayerTool(label: String, onClick: () -> Unit) {
    Text(label, color = Color.White.copy(alpha = .9f), fontSize = 12.sp,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp))
}

private fun formatTime(seconds: Float): String {
    if (!seconds.isFinite() || seconds < 0f) return "00:00"
    val total = seconds.toInt()
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val secs = total % 60
    return if (hours > 0) "%02d:%02d:%02d".format(hours, minutes, secs)
    else "%02d:%02d".format(minutes, secs)
}

// 播放器弹出菜单（字幕/画面/声音/倍速）：AlertDialog 只能居中，横屏会盖住画面中间；
// 用 Dialog + Box 对齐：横屏放右侧（留出左边看视频），竖屏居中
@Composable
private fun SideDialog(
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

private val SUBTITLE_EXTS = setOf("srt", "ass", "ssa", "vtt", "sub", "smi")

// 列出所有已设字幕文件夹里的字幕文件（IO 线程调用；授权丢了的文件夹跳过）
private fun listSubtitleFiles(context: android.content.Context, folderUris: List<String>): List<SubtitleFile> {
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
private fun subtitleMatchRank(fileName: String, videoBaseName: String): Int {
    val base = fileName.substringBeforeLast('.', fileName).lowercase()
    val video = videoBaseName.lowercase()
    return when {
        base == video -> 0
        base.startsWith("$video.") -> 1
        else -> 2
    }
}

private fun sortSubtitleFiles(files: List<SubtitleFile>, videoBaseName: String): List<SubtitleFile> {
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
private fun findBestSubtitleMatch(files: List<SubtitleFile>, videoBaseName: String): SubtitleFile? {
    val first = sortSubtitleFiles(files, videoBaseName).firstOrNull() ?: return null
    return if (subtitleMatchRank(first.name, videoBaseName) < 2) first else null
}
