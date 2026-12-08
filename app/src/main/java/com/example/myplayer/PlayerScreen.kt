package com.example.myplayer

import android.view.SurfaceHolder
import android.view.WindowManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.provider.OpenableColumns
import android.view.SurfaceView
import android.media.AudioManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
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
    pipAspectRatio: android.util.Rational = android.util.Rational(16, 9)
) {
    val context = LocalContext.current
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
    val scope = rememberCoroutineScope()
    var gestureHint by remember { mutableStateOf("") }
    // 切歌后清掉：外挂字幕名只属于当前视频
    var externalSubtitleName by remember(uri) { mutableStateOf("") }
    // 发起选择时记下当时的 uri；选完若已切歌就丢弃，避免字幕写到新视频上
    var subtitleTargetUri by remember { mutableStateOf("") }
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked == null || subtitleTargetUri != uri) return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.takePersistableUriPermission(picked, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val display = context.contentResolver.query(picked, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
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
                gestureHint = "字幕文件读取失败"
                return@launch
            }
            if (subtitleTargetUri != uri) return@launch
            // MpvPlayer.addSubtitle 按 JNI sub-add 返回值返回 Boolean（另一侧改造中）；只在成功时显示已加载
            val ok = player.addSubtitle(loaded.first)
            if (ok) {
                externalSubtitleName = loaded.second
            } else {
                gestureHint = "字幕加载失败，请换一个文件试试"
            }
        }
    }
    var landscape by remember { mutableStateOf(false) }
    var loopEnabled by remember(uri) { mutableStateOf(false) }
    var abStart by remember(uri) { mutableFloatStateOf(-1f) }
    var abEnd by remember(uri) { mutableFloatStateOf(-1f) }
    var timerMinutes by remember { mutableIntStateOf(0) }
    var timerActive by remember { mutableStateOf(false) }
    var leftHanded by remember { mutableStateOf(false) }
    var backgroundAudio by remember(uri) { mutableStateOf(false) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var seekPreview by remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(gestureHint, seekPreview) {
        if (gestureHint.isNotBlank() && seekPreview < 0f) {
            delay(850)
            gestureHint = ""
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
            player.setProperty("panscan", "0")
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
        }
        onDispose { saveHistory(); player.release(); activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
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
            delay(1000)
        }
    }

    LaunchedEffect(controlsVisible, playing, infoPanelVisible) {
        if (controlsVisible && playing && !infoPanelVisible) {
            delay(4500)
            controlsVisible = false
        }
    }

    LaunchedEffect(uri) {
        fileSize = runCatching {
            context.contentResolver.query(android.net.Uri.parse(uri), arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    LaunchedEffect(timerActive, timerMinutes) { if (timerActive && timerMinutes > 0) { delay(timerMinutes * 60_000L); player.setPaused(true); playing = false; timerActive = false; timerMinutes = 0 } }

    // 手势层挂在最外层全屏容器上（原来挂在视频 Surface 上，黑边区域收不到手势）。
    // 两个 pointerInput 的顺序有讲究：拖拽在链上位于点按内侧，主流程（Main）先跑到拖拽，
    // 此时 down 是否被消费只反映子控件（按钮/进度条）；点按随后才消费 down。
    // 所以拖拽层用 down.isConsumed 判断手势是否落在子控件上，落在控件上就让给控件。
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black)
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
        key(uri) { AndroidView(
            modifier = Modifier.size(fittedWidth, fittedHeight).align(Alignment.Center),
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
                Row(
                    Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 86.dp)
                        .clip(RoundedCornerShape(32.dp))
                        .background(Color.Black.copy(alpha = .48f))
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    FloatingPlayerButton("1×", "倍速") { activeTool = "倍速" }
                    FloatingPlayerButton("▣", "截屏") { player.command("screenshot"); gestureHint = "已截屏" }
                    FloatingPlayerButton("▱", "旋转") {
                        landscape = !landscape
                        activity?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                    FloatingPlayerButton("›", "更多") { activeTool = "更多控制" }
                }

                Row(
                    Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 12.dp)
                        .clip(RoundedCornerShape(32.dp))
                        .background(Color.Black.copy(alpha = .48f))
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FloatingPlayerButton("ⓘ", "视频信息") { infoPanelVisible = !infoPanelVisible; controlsVisible = true }
                    FloatingPlayerButton("♫", "音轨与声道") { activeTool = "音轨" }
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
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatTime(position), color = Color.White, fontSize = 13.sp)
                        Text("-${formatTime((duration - position).coerceAtLeast(0f))}", color = Color.White, fontSize = 13.sp)
                    }
                    Slider(
                        value = if (duration > 0f) position.coerceIn(0f, duration) else 0f,
                        onValueChange = { position = it },
                        onValueChangeFinished = { player.seekTo(position.toDouble()) },
                        valueRange = 0f..(duration.takeIf { it > 0f } ?: 1f),
                        enabled = ready && duration > 0f,
                        modifier = Modifier.height(28.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF83DCCB),
                            activeTrackColor = Color(0xFF83DCCB),
                            inactiveTrackColor = Color.White.copy(alpha = .42f)
                        )
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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
                }

                Row(
                    Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 104.dp)
                        .clip(RoundedCornerShape(30.dp))
                        .background(Color.Black.copy(alpha = .48f))
                        .padding(horizontal = 7.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FloatingPlayerButton("↔", "画面比例") { activeTool = "画面" }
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
        AlertDialog(
            onDismissRequest = { subtitleSettingsVisible = false },
            title = { Text("字幕设置") },
            text = {
                Column(Modifier.heightIn(max = 520.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    Text("字幕来源", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().clickable { subtitleTargetUri = uri; subtitlePicker.launch(arrayOf("application/x-subrip", "text/vtt", "text/plain", "application/octet-stream", "application/x-ass", "application/x-ssa")) }.padding(vertical = 12.dp)) { Text("＋ 添加外部字幕文件", color = Color.White) }
                    if (externalSubtitleName.isNotBlank()) Text("已加载：$externalSubtitleName", color = PlayerMuted, fontSize = 11.sp)
                    Row(Modifier.fillMaxWidth().clickable { player.setProperty("sid", "auto") }.padding(vertical = 8.dp)) { Text("自动选择内置字幕", color = Color.White) }
                    Row(Modifier.fillMaxWidth().clickable { player.setProperty("sid", "no") }.padding(vertical = 8.dp)) { Text("关闭字幕", color = Color.White) }
                    tracks.filter { it.type == "sub" }.forEach { track ->
                        Row(Modifier.fillMaxWidth().clickable { player.setProperty("sid", track.id) }.padding(vertical = 8.dp)) {
                            Text((track.title.ifBlank { track.language.ifBlank { "字幕轨道 ${track.id}" } }) + if (track.selected) " ✓" else "", color = if (track.selected) PlayerAccent else Color.White)
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = .15f))
                    Text("字幕同步", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Text("时间偏移：${"%.1f".format(subtitleDelay)} 秒", color = Color.White)
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf(-1f, -0.5f, -0.1f, 0.1f, 0.5f, 1f).forEach { delta ->
                            TextButton(onClick = { subtitleDelay = (subtitleDelay + delta).coerceIn(-30f, 30f); player.setProperty("sub-delay", subtitleDelay.toString()); playerPrefs.edit().putString("sub-delay", subtitleDelay.toString()).apply() }) { Text(if (delta > 0) "+$delta" else "$delta") }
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
                        Row(Modifier.fillMaxWidth().clickable { subtitleColor = value; player.setProperty("sub-color", value); playerPrefs.edit().putString("sub-color", value).apply() }.padding(vertical = 7.dp)) { Text("●  $label", color = if (subtitleColor == value) PlayerAccent else Color.White) }
                    }
                    Row(Modifier.fillMaxWidth().clickable { subtitleBold = !subtitleBold; player.setProperty("sub-bold", if (subtitleBold) "yes" else "no"); playerPrefs.edit().putString("sub-bold", if (subtitleBold) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (subtitleBold) "✓ 粗体字幕" else "□ 粗体字幕", color = Color.White) }
                    TextButton(onClick = {
                        subtitleScale=1f; subtitleDelay=0f; subtitlePosition=100f; subtitleBorder=2f; subtitleBold=false; subtitleColor="#FFFFFF"
                        player.setProperty("sub-scale","1"); player.setProperty("sub-delay","0"); player.setProperty("sub-pos","100"); player.setProperty("sub-border-size","2"); player.setProperty("sub-color","#FFFFFF"); player.setProperty("sub-border-color","#000000"); player.setProperty("sub-bold","no")
                        playerPrefs.edit().putString("sub-scale","1").putString("sub-delay","0").putString("sub-pos","100").putString("sub-border-size","2").putString("sub-color","#FFFFFF").putString("sub-border-color","#000000").putString("sub-bold","no").apply()
                    }) { Text("恢复默认字幕样式") }
                }
            },
            confirmButton = { TextButton(onClick = { subtitleSettingsVisible = false }) { Text("完成") } },
            containerColor = Color(0xFF151D26), titleContentColor = Color.White, textContentColor = PlayerMuted
        )
    }

    if (!pipMode) activeTool?.let { tool ->
        val available = if (tool == "字幕") tracks.filter { it.type == "sub" } else tracks.filter { it.type == "audio" }
        val options = when (tool) {
            "倍速" -> listOf("0.5×" to "0.5", "0.75×" to "0.75", "1.0×" to "1.0", "1.25×" to "1.25", "1.5×" to "1.5", "2.0×" to "2.0", "3.0×" to "3.0")
            "画面" -> listOf("保持原始比例" to "no", "放大 1.25×" to "zoom:0.3219", "放大 1.5×" to "zoom:0.585", "放大 2×" to "zoom:1.0", "缩小 0.75×" to "zoom:-0.415", "恢复默认缩放" to "zoom:0")
            else -> emptyList()
        }
        AlertDialog(
            onDismissRequest = { activeTool = null },
            title = { Text(tool) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    if (tool == "字幕" || tool == "音轨") {
                        val property = if (tool == "字幕") "sid" else "aid"
                        Row(Modifier.fillMaxWidth().clickable {
                            // “自动选择音轨”必须是 aid=auto；aid=no 会静音（之前误写成 no）
                            if (tool == "音轨") player.setProperty("aid", "auto") else player.setProperty(property, "no")
                            activeTool = null
                        }.padding(vertical = 12.dp)) {
                            Text(if (tool == "字幕") "关闭字幕" else "自动选择音轨", color = Color.White)
                        }
                        if (tool == "音轨") {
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
                    } else if (tool == "倍速" || tool == "画面") {
                        options.forEach { option ->
                            Row(Modifier.fillMaxWidth().clickable {
                                if (tool == "倍速") {
                                    player.setProperty("speed", option.second)
                                } else if (option.second.startsWith("zoom:")) {
                                    player.setProperty("video-zoom", option.second.substringAfter(':'))
                                } else {
                                    player.setProperty("video-aspect-override", "no")
                                }
                                activeTool = null
                            }.padding(vertical = 12.dp)) { Text(option.first, color = Color.White) }
                        }
                    } else if (tool == "更多控制") {
                        listOf("循环", "定时", "AB重复", "截屏", "后台播放", "旋转屏幕", "切换左右手势").forEach { action ->
                            Row(Modifier.fillMaxWidth().clickable {
                                when (action) {
                                    "循环" -> { loopEnabled = !loopEnabled; player.setProperty("loop-file", if (loopEnabled) "inf" else "no"); activeTool = null }
                                    "定时" -> activeTool = "定时"
                                    "AB重复" -> { if (abStart < 0f || abEnd >= 0f) { abStart = position; abEnd = -1f } else { abEnd = position.coerceAtLeast(abStart + 0.5f); player.setProperty("ab-loop-a", abStart.toString()); player.setProperty("ab-loop-b", abEnd.toString()); activeTool = null } }
                                    "截屏" -> { player.command("screenshot"); activeTool = null }
                                    "后台播放" -> { backgroundAudio = !backgroundAudio; player.setProperty("vid", if (backgroundAudio) "no" else "auto"); activeTool = null }
                                    "旋转屏幕" -> { landscape = !landscape; activity?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; activeTool = null }
                                    "切换左右手势" -> { leftHanded = !leftHanded; activeTool = null }
                                }
                            }.padding(vertical = 12.dp)) { Text(action, color = Color.White) }
                        }
                        if (abStart >= 0f) Text(if (abEnd < 0f) "A 点已设置，再点一次设置 B 点" else "AB 循环已启用", color = PlayerMuted, fontSize = 11.sp)
                    } else if (tool == "定时") {
                        listOf(5, 10, 15, 30, 45, 60, 90).forEach { mins ->
                            Row(Modifier.fillMaxWidth().clickable { timerMinutes = mins; timerActive = true; activeTool = null }.padding(vertical = 12.dp)) { Text(mins.toString() + " 分钟后停止", color = Color.White) }
                        }
                        Row(Modifier.fillMaxWidth().clickable { timerActive = false; timerMinutes = 0; activeTool = null }.padding(vertical = 12.dp)) { Text("取消定时", color = Color.White) }
                    } else {
                        Row(Modifier.fillMaxWidth().clickable {
                            player.setPaused(true); playing = false; activeTool = null
                        }.padding(vertical = 12.dp)) { Text("暂停播放", color = Color.White) }
                        Row(Modifier.fillMaxWidth().clickable {
                            player.setPaused(false); playing = true; activeTool = null
                        }.padding(vertical = 12.dp)) { Text("继续播放", color = Color.White) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { activeTool = null }) { Text("关闭") } },
            containerColor = Color(0xFF151D26),
            titleContentColor = Color.White,
            textContentColor = PlayerMuted
        )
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

@Composable
private fun FloatingPlayerButton(icon: String, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .background(Color.Black.copy(alpha = .28f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(icon, color = Color.White, fontSize = if (icon.length > 2) 12.sp else 23.sp,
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
