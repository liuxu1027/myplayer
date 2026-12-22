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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull


// Internal state keys (never shown; display text comes from string resources)
private const val TOOL_SPEED = "speed"
private const val TOOL_AUDIO = "audio"
private const val TOOL_SUBTITLE = "subtitle"
private const val MORE_SUB_TIMER = "timer"
private const val HINT_KIND_SEEK = "seek"
private const val HINT_KIND_SPEED = "speed"

@Composable
fun PlayerScreen(
    uri: String,
    onBack: () -> Unit,
    queue: List<String> = listOf(uri),
    onSelectMedia: (String) -> Unit = {},
    resumePositionMs: Long = 0L,
    onVideoAspectChanged: (android.util.Rational) -> Unit = {},
    onBackgroundAudioChanged: (Boolean) -> Unit = {},
    onPlayingChanged: (Boolean) -> Unit = {},
    pipAspectRatio: android.util.Rational = android.util.Rational(16, 9),
    initialAspect: Float = 0f
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val player = remember(uri) { MpvPlayer() }
    val activity = context as? android.app.Activity
    val view = LocalView.current
    val pipMode = (activity as? MainActivity)?.pipMode ?: false
    // S-07：ContentResolver.query 是 Binder 调用，不能在 remember 块（主线程）里同步做。
    // 先用 URI 推断的兜底名立即显示，再异步查询真实显示名替换。
    var displayName by remember(uri) {
        mutableStateOf(
            uri.substringAfterLast('/').substringBefore('?').removeSuffix(".myhide").ifBlank { context.getString(R.string.player_media_playback) }
        )
    }
    var realPath by remember(uri) { mutableStateOf(android.net.Uri.decode(uri).removePrefix("file://")) }
    LaunchedEffect(uri) {
        val resolved = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.query(android.net.Uri.parse(uri), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
        }
        if (resolved != null) displayName = resolved.removeSuffix(".myhide").ifBlank { context.getString(R.string.player_media_playback) }
        // 路径行显示真实文件路径，不显示 content:// 内部地址（查不到时保留上面的兜底）
        val dataPath = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.query(android.net.Uri.parse(uri), arrayOf(android.provider.MediaStore.MediaColumns.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
        }
        if (!dataPath.isNullOrBlank()) realPath = dataPath
    }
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
            // S-02：手势调的是窗口亮度，退出播放器必须还原，
            // 否则首页/设置会继承播放器里调出的亮度（调到 2% 后整个 App 全黑）。
            window?.let { w ->
                val attrs = w.attributes
                attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                w.attributes = attrs
            }
        }
    }

    // libmpv 初始化三态：0=初始化中 1=成功 2=失败（初始化中不显示失败文案）
    var initState by remember { mutableStateOf(0) }
    val ready = initState == 1
    var surfaceReady by remember(uri) { mutableStateOf(false) }
    var currentSurface by remember(uri) { mutableStateOf<android.view.Surface?>(null) }
    var surfaceViewRef by remember(uri) { mutableStateOf<android.view.SurfaceView?>(null) }
    var mediaLoadStarted by remember(uri) { mutableStateOf(false) }
    var fileLoaded by remember(uri) { mutableStateOf(false) }
    var resumeApplied by remember(uri) { mutableStateOf(false) }
    // 按 uri 记住：切集时新 mpv 实例默认自动播放，状态同步重置为播放中，
    // 否则连播切集后通知栏/播放按钮会显示已暂停（上一集播完时被设成 false）。
    var playing by remember(uri) { mutableStateOf(true) }
    var controlsVisible by remember { mutableStateOf(true) }
    // DLNA 投屏：弹窗/搜索是页面状态；会话状态（设备/推流服务/进度）委托给
    // CastSession 单例，退出播放页不清零（见 DlnaCast.kt），界面永远如实显示
    var castDialogVisible by remember { mutableStateOf(false) }
    var castDevices by remember { mutableStateOf<List<DlnaDevice>>(emptyList()) }
    var castSearching by remember { mutableStateOf(false) }
    var castDevice by CastSession.device
    var castServer by CastSession.server
    var castPlaying by CastSession.playing
    var castPosition by CastSession.position
    var castMessage by remember { mutableStateOf("") }
    // 接收端不支持 Pause 时的兜底：Stop 停住并记住位置，继续时重新推流+Seek
    var castMediaUrl by CastSession.mediaUrl
    var castSubtitleUrl by CastSession.subtitleUrl
    var castMime by CastSession.mime
    var castPausedAt by CastSession.pausedAt
    var castUri by CastSession.uri
    var castTitle by CastSession.title
    // 锁屏：锁定后隐藏全部控制栏、手势层不响应，只留小解锁按钮，防换手误触。
    // 不按 uri 记住：连播切集不自动解锁（锁着看下一集正是使用场景）；退出播放器重进才重置。
    var locked by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }
    // 加载/缓冲/失败提示（网络播放尤其需要，本地文件一般一闪而过）
    var buffering by remember(uri) { mutableStateOf(false) }
    var bufferingPercent by remember(uri) { mutableIntStateOf(0) }
    var loadFailed by remember(uri) { mutableStateOf(false) }
    var videoAspect by remember(uri) { mutableFloatStateOf(initialAspect) } // 媒体库宽高预置，切换瞬间比例就对；0=未知等轮询
    var videoWidth by remember(uri) { mutableIntStateOf(0) }
    var videoHeight by remember(uri) { mutableIntStateOf(0) }
    var videoFps by remember(uri) { mutableFloatStateOf(0f) }
    var videoBitrate by remember(uri) { mutableLongStateOf(-1L) }
    var videoCodec by remember(uri) { mutableStateOf("") }
    var tracks by remember(uri) { mutableStateOf<List<MediaTrack>>(emptyList()) }
    var infoPanelVisible by remember { mutableStateOf(false) }
    var fileSize by remember(uri) { mutableLongStateOf(-1L) }
    // S-07：getType 同样是 Binder 调用，挪到 IO 线程异步取
    var mediaMime by remember(uri) { mutableStateOf("") }
    LaunchedEffect(uri) {
        mediaMime = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.getType(android.net.Uri.parse(uri)) }.getOrNull().orEmpty()
        }
    }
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
    // 高级画面：HDR / 缩放 / 平滑运动 / 降噪 / 色彩管理 / 裁剪 / 截屏（player_settings 持久化，初始化时统一刷进 mpv）
    var advancedVideoMode by remember { mutableStateOf(false) }
    var advToneMapping by remember { mutableStateOf(playerPrefs.getString("tone-mapping", "auto") ?: "auto") }
    var advGamutMapping by remember { mutableStateOf(playerPrefs.getString("gamut-mapping", "auto") ?: "auto") }
    var advTargetPeak by remember { mutableStateOf(playerPrefs.getString("target-peak", "auto") ?: "auto") }
    var advHdrComputePeak by remember { mutableStateOf(playerPrefs.getString("hdr-compute-peak", "no") == "yes") }
    var advScale by remember { mutableStateOf(playerPrefs.getString("scale", "bilinear") ?: "bilinear") }
    var advDscale by remember { mutableStateOf(playerPrefs.getString("dscale", "bilinear") ?: "bilinear") }
    var advCscale by remember { mutableStateOf(playerPrefs.getString("cscale", "bilinear") ?: "bilinear") }
    var advSigmoidUp by remember { mutableStateOf(playerPrefs.getString("sigmoid-upscaling", "no") == "yes") }
    var advLinearUp by remember { mutableStateOf(playerPrefs.getString("linear-upscaling", "no") == "yes") }
    var advLinearDown by remember { mutableStateOf(playerPrefs.getString("linear-downscaling", "no") == "yes") }
    var advCorrectDown by remember { mutableStateOf(playerPrefs.getString("correct-downscaling", "no") == "yes") }
    var advInterpolation by remember { mutableStateOf(playerPrefs.getString("interpolation", "no") == "yes") }
    var advVideoSync by remember { mutableStateOf(playerPrefs.getString("video-sync", "audio") ?: "audio") }
    var advTscale by remember { mutableStateOf(playerPrefs.getString("tscale", "oversample") ?: "oversample") }
    var hqdn3dOn by remember { mutableStateOf(playerPrefs.getString("hqdn3d", "no") == "yes") }
    var hqdn3dSpatial by remember { mutableFloatStateOf(playerPrefs.getString("hqdn3d-spatial", "4")?.toFloatOrNull() ?: 4f) }
    var hqdn3dTemporal by remember { mutableFloatStateOf(playerPrefs.getString("hqdn3d-temporal", "6")?.toFloatOrNull() ?: 6f) }
    var gradfunOn by remember { mutableStateOf(playerPrefs.getString("gradfun", "no") == "yes") }
    var gradfunStrength by remember { mutableFloatStateOf(playerPrefs.getString("gradfun-strength", "1.2")?.toFloatOrNull() ?: 1.2f) }
    var advOutputLevels by remember { mutableStateOf(playerPrefs.getString("video-output-levels", "auto") ?: "auto") }
    var advDitherDepth by remember { mutableStateOf(playerPrefs.getString("dither-depth", "auto") ?: "auto") }
    var advTargetPrim by remember { mutableStateOf(playerPrefs.getString("target-prim", "auto") ?: "auto") }
    var advTargetTrc by remember { mutableStateOf(playerPrefs.getString("target-trc", "auto") ?: "auto") }
    var advIccAuto by remember { mutableStateOf(playerPrefs.getString("icc-profile-auto", "no") == "yes") }
    var advIccPath by remember { mutableStateOf(playerPrefs.getString("icc-profile", "") ?: "") }
    var cropLeft by remember { mutableFloatStateOf(playerPrefs.getString("crop-l", "0")?.toFloatOrNull() ?: 0f) }
    var cropRight by remember { mutableFloatStateOf(playerPrefs.getString("crop-r", "0")?.toFloatOrNull() ?: 0f) }
    var cropTop by remember { mutableFloatStateOf(playerPrefs.getString("crop-t", "0")?.toFloatOrNull() ?: 0f) }
    var cropBottom by remember { mutableFloatStateOf(playerPrefs.getString("crop-b", "0")?.toFloatOrNull() ?: 0f) }
    var shotFormat by remember { mutableStateOf(playerPrefs.getString("screenshot-format", "png") ?: "png") }
    var shotJpegQuality by remember { mutableFloatStateOf(playerPrefs.getString("screenshot-jpeg-quality", "90")?.toFloatOrNull() ?: 90f) }
    var shotPngCompression by remember { mutableFloatStateOf(playerPrefs.getString("screenshot-png-compression", "7")?.toFloatOrNull() ?: 7f) }
    var shotTemplate by remember { mutableStateOf(playerPrefs.getString("screenshot-template", "") ?: "") }
    // 字幕更多样式：字体 / 阴影 / 背景 / 描边颜色 / 边距 / 对齐 / 模糊 / 间距 / ASS 覆盖 / 第二字幕
    var subFont by remember { mutableStateOf(playerPrefs.getString("sub-font", "") ?: "") }
    var subShadowOffset by remember { mutableFloatStateOf(playerPrefs.getString("sub-shadow-offset", "0")?.toFloatOrNull() ?: 0f) }
    var subShadowColor by remember { mutableStateOf(playerPrefs.getString("sub-shadow-color", "#000000") ?: "#000000") }
    var subBackColor by remember { mutableStateOf(playerPrefs.getString("sub-back-color", "#00000000") ?: "#00000000") }
    var subBorderColor by remember { mutableStateOf(playerPrefs.getString("sub-border-color", "#000000") ?: "#000000") }
    var subMarginX by remember { mutableFloatStateOf(playerPrefs.getString("sub-margin-x", "25")?.toFloatOrNull() ?: 25f) }
    var subMarginY by remember { mutableFloatStateOf(playerPrefs.getString("sub-margin-y", "22")?.toFloatOrNull() ?: 22f) }
    var subAlignX by remember { mutableStateOf(playerPrefs.getString("sub-align-x", "center") ?: "center") }
    var subAlignY by remember { mutableStateOf(playerPrefs.getString("sub-align-y", "bottom") ?: "bottom") }
    var subJustify by remember { mutableStateOf(playerPrefs.getString("sub-justify", "auto") ?: "auto") }
    var subBlur by remember { mutableFloatStateOf(playerPrefs.getString("sub-blur", "0")?.toFloatOrNull() ?: 0f) }
    var subSpacing by remember { mutableFloatStateOf(playerPrefs.getString("sub-spacing", "0")?.toFloatOrNull() ?: 0f) }
    var assStyleOverride by remember { mutableStateOf(playerPrefs.getString("ass-style-override", "no") == "yes") }
    var secondarySid by remember { mutableStateOf(playerPrefs.getString("secondary-sid", "no") ?: "no") }
    // 声音设置：同上持久化；音效走 af 滤镜链
    var volumeBoost by remember { mutableFloatStateOf(playerPrefs.getString("volume-boost", "100")?.toFloatOrNull() ?: 100f) }
    var audioDelay by remember { mutableFloatStateOf(playerPrefs.getString("audio-delay", "0")?.toFloatOrNull() ?: 0f) }
    var dynaudnormOn by remember { mutableStateOf(playerPrefs.getString("dynaudnorm", "no") == "yes") }
    var extrastereoOn by remember { mutableStateOf(playerPrefs.getString("extrastereo", "no") == "yes") }
    var earwaxOn by remember { mutableStateOf(playerPrefs.getString("earwax", "no") == "yes") }
    var bassGain by remember { mutableFloatStateOf(playerPrefs.getString("bass-gain", "0")?.toFloatOrNull() ?: 0f) }
    var trebleGain by remember { mutableFloatStateOf(playerPrefs.getString("treble-gain", "0")?.toFloatOrNull() ?: 0f) }
    val scope = rememberCoroutineScope()
    // 退出播放页（composition 销毁）才停投屏：息屏/切后台/PiP 都不销毁
    // composition，不受影响；切集只是 uri 变化，也不走这里。
    // 以前这里只停本地推流服务、不给接收端发 Stop，电脑端继续播、重进显示
    // 未连接、再投屏双流。现在发 Stop，成功才清会话；失败保留会话，
    // 重进播放页如实显示已连接，可断开或重新投屏（重新投屏先 Stop 旧流）。
    DisposableEffect(Unit) {
        onDispose {
            val device = CastSession.device.value
            val server = CastSession.server.value
            if (device == null) {
                server?.stop()
                if (server != null) CastSession.clear()
            } else {
                val gen = CastSession.generation
                // composition 已销毁，scope 随之取消；用独立协程发 Stop
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    val stopped = DlnaSoap.stop(device)
                    server?.stop()
                    if (stopped && CastSession.generation == gen) {
                        CastSession.clear()
                        PlaybackControl.castDeviceName = ""
                        stopPlaybackService(context)
                    } else if (CastSession.generation == gen) {
                        // Stop 没送达：会话保留待重进处理，推流服务已停
                        CastSession.server.value = null
                        CastSession.playing.value = false
                    }
                }
            }
        }
    }
    var gestureHint by remember { mutableStateOf("") }
    // Hint category for the keep-visible logic, kept separate from the display text
    // so localized hint wording can never break it ("" = ordinary timed hint).
    var gestureHintKind by remember { mutableStateOf("") }
    fun showGestureHint(text: String, kind: String = "") {
        gestureHintKind = kind
        gestureHint = text
    }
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
                if (!silent) showGestureHint(context.getString(R.string.player_subtitle_file_read_failed))
                return@launch
            }
            if (targetUri != uri) return@launch
            // MpvPlayer.addSubtitle 按 JNI sub-add 返回值返回 Boolean（另一侧改造中）；只在成功时显示已加载
            val ok = player.addSubtitle(loaded.first)
            if (ok) {
                externalSubtitleName = loaded.second
                if (silent) showGestureHint(context.getString(R.string.player_subtitle_auto_loaded, loaded.second))
            } else if (!silent) {
                showGestureHint(context.getString(R.string.player_subtitle_load_failed))
            }
        }
    }
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked == null || subtitleTargetUri != uri) return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.takePersistableUriPermission(picked, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        loadExternalSubtitle(picked)
    }
    // ICC 文件：选一次就复制到 cache，之后直接用缓存路径
    val iccPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val target = java.io.File(context.cacheDir, "icc_profile.icc")
                    context.contentResolver.openInputStream(picked)?.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                        ?: return@runCatching null
                    target.absolutePath
                }.getOrNull()
            }
            if (ok != null) {
                advIccPath = ok
                playerPrefs.edit().putString("icc-profile", ok).apply()
                player.setProperty("icc-profile", ok)
                showGestureHint(context.getString(R.string.player_icc_applied))
            } else {
                showGestureHint(context.getString(R.string.player_icc_read_failed))
            }
        }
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
                showGestureHint(err)
            }
        }
    }
    var landscape by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        when (playerPrefs.getString("default-orientation", "auto")) {
            "landscape" -> { landscape = true; activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
            "portrait" -> { landscape = false; activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            else -> activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
    }
    var loopEnabled by remember(uri) { mutableStateOf(false) }
    var abStart by remember(uri) { mutableFloatStateOf(-1f) }
    var abEnd by remember(uri) { mutableFloatStateOf(-1f) }
    var timerMinutes by remember { mutableIntStateOf(0) }
    var timerActive by remember { mutableStateOf(false) }
    var timerEndMs by remember { mutableLongStateOf(0L) }
    var timerRemainingSec by remember { mutableIntStateOf(0) }
    // Round-2：倍速按钮显示当前值；画面比例循环（0=适应 1=拉伸 2=裁剪）；更多改内联展开
    var speedLabel by remember(uri) { mutableStateOf(playerPrefs.getString("speed", "1.0") ?: "1.0") }
    // 长按倍速：倍速弹窗里可选（1.5–8 倍），默认 2 倍；按住加速、松手恢复 speedLabel
    var longPressSpeed by remember(uri) { mutableStateOf(playerPrefs.getString("long-press-speed", "2.0") ?: "2.0") }
    var longPressBoosting by remember { mutableStateOf(false) }
    // 进度条拖动预览图（YouTube 式）：拖动中抽帧显示小图，松手才真正跳转
    var scrubbing by remember(uri) { mutableStateOf(false) }
    var scrubPreviewTime by remember(uri) { mutableFloatStateOf(-1f) }
    var scrubPreviewBitmap by remember(uri) { mutableStateOf<android.graphics.Bitmap?>(null) }
    // 抽帧器懒创建：第一次拖进度条时才在后台建，避免切集时在主线程 setDataSource 卡顿
    val previewRetrieverHolder = remember(uri) { arrayOfNulls<android.media.MediaMetadataRetriever>(1) }
    val previewCache = remember(uri) { mutableMapOf<Int, android.graphics.Bitmap>() }
    val previewMutex = remember { Mutex() }
    DisposableEffect(uri) {
        onDispose {
            // 抽帧在 IO 持 previewMutex 用同一个 retriever，这里不能直接 release 并发释放；
            // 拿得到锁就当场放，拿不到就排队等抽帧结束再放
            val holder = previewRetrieverHolder
            if (previewMutex.tryLock()) {
                runCatching { holder[0]?.release() }; holder[0] = null; previewMutex.unlock()
            } else {
                scope.launch { previewMutex.withLock { runCatching { holder[0]?.release() }; holder[0] = null } }
            }
        }
    }
    var aspectMode by remember { mutableIntStateOf(0) }
    var moreExpanded by remember { mutableStateOf(false) }
    var moreSub by remember { mutableStateOf<String?>(null) }
    var gestureHintDurationMs by remember { mutableLongStateOf(850L) }
    // 音量/亮度提示的计时令牌：每次竖滑移动和松手都递增，强制重启消失计时。
    // 只靠 gestureHint 字符串做 key 时，百分比不变就不重启；松手后也没有新事件，
    // 一旦计时被 seekPreview/longPressBoosting 的残留状态挡住，图标就常驻屏幕中央。
    var gestureHintToken by remember { mutableLongStateOf(0L) }
    var leftHanded by remember { mutableStateOf(false) }
    var backgroundAudio by remember(uri) { mutableStateOf(false) }
    var flipH by remember(uri) { mutableStateOf(false) }
    var flipV by remember(uri) { mutableStateOf(false) }
    // 视频滤镜链：裁剪 + 降噪 + 翻转 + 锐化拼在同一条 vf 里（vf 是一整条，单独写会互相覆盖；切歌时 remember(uri) 的翻转自动归零，其余是持久偏好）
    val applyVideoFilters = {
        val parts = mutableListOf<String>()
        // 裁剪：按百分比算像素（video-params 实时读，初始化时读不到就跳过）
        val vw = player.numericProperty("video-params/w")
        val vh = player.numericProperty("video-params/h")
        if (vw > 0 && vh > 0 && (cropLeft > 0f || cropRight > 0f || cropTop > 0f || cropBottom > 0f)) {
            val cw = (vw * (100f - cropLeft - cropRight) / 100f).toInt()
            val ch = (vh * (100f - cropTop - cropBottom) / 100f).toInt()
            val cx = (vw * cropLeft / 100f).toInt()
            val cy = (vh * cropTop / 100f).toInt()
            if (cw > 0 && ch > 0) parts += "crop=$cw:$ch:$cx:$cy"
        }
        if (hqdn3dOn) parts += "hqdn3d=${String.format(java.util.Locale.US, "%.1f", hqdn3dSpatial)}:${String.format(java.util.Locale.US, "%.1f", hqdn3dSpatial * 0.75f)}:${String.format(java.util.Locale.US, "%.1f", hqdn3dTemporal)}:${String.format(java.util.Locale.US, "%.1f", hqdn3dTemporal * 0.75f)}"
        if (gradfunOn) parts += "gradfun=${String.format(java.util.Locale.US, "%.2f", gradfunStrength)}:16"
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
    // 预览抽帧：进度条拖动与横滑快进共用。拖动中每 150ms 抽一帧跟手指走（允许慢一截），不等停顿
    val latestUri by rememberUpdatedState(uri)
    LaunchedEffect(uri, scrubbing, seekPreview >= 0f) {
        val effectUri = uri
        // 空闲清掉旧帧：否则下一次横滑/拖动第一帧显示上次最后一帧
        if (!scrubbing && seekPreview < 0f) { scrubPreviewBitmap = null; return@LaunchedEffect }
        while (scrubbing || seekPreview >= 0f) {
            val target = if (scrubbing) scrubPreviewTime else seekPreview
            if (target >= 0f) {
                val bucket = target.toInt()
                val cached = previewCache[bucket]
                if (cached != null) {
                    scrubPreviewBitmap = cached
                } else {
                    val bitmap = withContext(Dispatchers.IO) {
                        previewMutex.withLock {
                            runCatching {
                                val retriever = previewRetrieverHolder[0] ?: android.media.MediaMetadataRetriever()
                                    .apply { setDataSource(context, android.net.Uri.parse(uri)) }
                                    .also { previewRetrieverHolder[0] = it }
                                retriever.getFrameAtTime((target * 1_000_000f).toLong(), android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                    ?.let { frame ->
                                        val scaledHeight = (320f * frame.height / frame.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                                        android.graphics.Bitmap.createScaledBitmap(frame, 320, scaledHeight, true)
                                    }
                            }.getOrNull()
                        }
                    }
                    if (bitmap != null && latestUri == effectUri) {
                        if (previewCache.size >= 24) previewCache.remove(previewCache.keys.first())
                        previewCache[bucket] = bitmap
                        scrubPreviewBitmap = bitmap
                    }
                }
            }
            delay(150)
        }
    }
    LaunchedEffect(gestureHint, gestureHintKind, seekPreview, gestureHintDurationMs, longPressBoosting, gestureHintToken) {
        // 只有横滑快进/快退和长按倍速的提示在手势进行中不消失；
        // 音量/亮度等其他提示不被 seekPreview/longPressBoosting 的残留状态挡住计时。
        // 分类看 gestureHintKind（英文内部键），不看提示文本，本地化后逻辑不变。
        val keepHint = (gestureHintKind == HINT_KIND_SEEK && seekPreview >= 0f) ||
            (gestureHintKind == HINT_KIND_SPEED && longPressBoosting)
        if (gestureHint.isNotBlank() && !keepHint) {
            delay(gestureHintDurationMs)
            showGestureHint("")
            gestureHintDurationMs = 850L
        }
    }
    // Round-2 截屏：mpv 先存到应用私有目录（一定能写），再复制进系统相册 Pictures/Screenshots，提示完整路径
    // 格式/命名按高级画面里的截屏设置来：扩展名跟格式走，命名模板 %f=视频名 %w=宽 %h=高 %t=时间戳
    val takeScreenshot = {
        scope.launch {
            showGestureHint(context.getString(R.string.player_saving_screenshot))
            val vw = player.numericProperty("video-params/w").toInt().coerceAtLeast(0)
            val vh = player.numericProperty("video-params/h").toInt().coerceAtLeast(0)
            val ext = when (shotFormat) { "jpg" -> "jpg"; "webp" -> "webp"; else -> "png" }
            val mime = when (shotFormat) { "jpg" -> "image/jpeg"; "webp" -> "image/webp"; else -> "image/png" }
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = java.io.File(context.filesDir, "screenshots").apply { if (!exists()) mkdirs() }
                    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                    val stage = java.io.File(dir, "${expandShotTemplate(shotTemplate, videoBaseName, vw, vh, stamp)}.$ext")
                    if (!player.screenshotToFile(stage.absolutePath)) return@runCatching context.getString(R.string.player_screenshot_failed_mpv)
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, stage.name)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Screenshots")
                            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                    }
                    val collection = if (android.os.Build.VERSION.SDK_INT >= 29) android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    val dest = context.contentResolver.insert(collection, values)
                        ?: return@runCatching context.getString(R.string.player_screenshot_failed_create)
                    context.contentResolver.openOutputStream(dest)?.use { out -> stage.inputStream().use { it.copyTo(out) } }
                        ?: return@runCatching context.getString(R.string.player_screenshot_failed_write)
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        context.contentResolver.update(dest, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    }
                    stage.delete()
                    context.getString(R.string.player_screenshot_saved, stage.name)
                }.getOrElse { context.getString(R.string.player_screenshot_failed_detail, it.localizedMessage ?: it.javaClass.simpleName) }
            }
            gestureHintDurationMs = 4000L
            showGestureHint(saved)
        }
    }
    // 捏合缩放总倍数 = 2^videoZoom（-1..2）；平移是总偏移占容器宽/高的比例。
    // 应用时先长画面框（吃黑边），长满后剩余倍数/偏移才交给 mpv 的 video-zoom/video-pan。
    var videoZoom by remember { mutableFloatStateOf(0f) }
    var videoPanX by remember { mutableFloatStateOf(0f) }
    var videoPanY by remember { mutableFloatStateOf(0f) }
    val audioManager = remember { context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager }
    val latestPlaying by rememberUpdatedState(playing)
    val latestLocked by rememberUpdatedState(locked)
    val latestSpeedLabel by rememberUpdatedState(speedLabel)
    val latestLongPressSpeed by rememberUpdatedState(longPressSpeed)
    val latestBackgroundAudio by rememberUpdatedState(backgroundAudio)
    val latestPosition by rememberUpdatedState(position)
    val latestDuration by rememberUpdatedState(duration)
    val latestQueue by rememberUpdatedState(queue)
    val latestOnSelectMedia by rememberUpdatedState(onSelectMedia)
    val latestCastDevice by rememberUpdatedState(castDevice)
    var eofNotice by remember(uri) { mutableStateOf(false) }
    var eofHandledForUri by remember(uri) { mutableStateOf(false) }
    // END_FILE and eof-reached can report the same ending through separate paths.
    // Share one guard so queue advancement and the end notice happen only once.
    fun handleEofOnce() {
        if (eofHandledForUri) return
        eofHandledForUri = true
        playing = false
        eofNotice = true
        val idx = latestQueue.indexOf(latestUri)
        if (idx >= 0 && idx < latestQueue.lastIndex) {
            latestOnSelectMedia(latestQueue[idx + 1])
        } else {
            showGestureHint(context.getString(R.string.player_playback_ended))
        }
    }
    // ---- DLNA 投屏：推流/暂停/断开共用逻辑（弹窗选设备、切集跟随、重投都走 startCast）----
    // 名字/真实路径/mime 现查，不依赖 displayName/realPath/mediaMime 的异步状态：
    // 切集跟随时那几个状态还没查回新一集的值。
    suspend fun startCast(device: DlnaDevice, forUri: String, startAt: Float): Boolean {
        castMessage = ""
        val ip = DlnaDiscovery.localIpv4()
        if (ip == null) {
            castMessage = context.getString(R.string.player_cast_no_lan)
            return false
        }
        val resolved = withContext(Dispatchers.IO) {
            val name = runCatching {
                context.contentResolver.query(android.net.Uri.parse(forUri), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
            val path = runCatching {
                context.contentResolver.query(android.net.Uri.parse(forUri), arrayOf(android.provider.MediaStore.MediaColumns.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
            val type = runCatching { context.contentResolver.getType(android.net.Uri.parse(forUri)) }.getOrNull()
            Triple(name, path, type)
        }
        val name = resolved.first?.removeSuffix(".myhide")?.takeIf { it.isNotBlank() }
            ?: forUri.substringAfterLast('/').substringBefore('?').removeSuffix(".myhide")
                .ifBlank { context.getString(R.string.player_media_playback) }
        val path = resolved.second?.takeIf { it.isNotBlank() }
            ?: android.net.Uri.decode(forUri).removePrefix("file://")
        val mime = dlnaMimeFor(name, resolved.third.orEmpty())
        // 同名 srt 找不到时（真实路径查不到/字幕在字幕文件夹里），用手机当前
        // 已加载的外挂字幕缓存文件——就是手机上正显示的那份。切集跟随时
        // externalSubtitleName 已按新 uri 重置为空，不会误推上一集的字幕。
        val srt = findSameNameSrt(path) ?: if (
            forUri == uri && externalSubtitleName.endsWith(".srt", ignoreCase = true)
        ) {
            java.io.File(context.cacheDir, "external_subtitle.srt").takeIf { it.isFile }
        } else null
        val server = DlnaMediaServer(context, forUri, path, mime, srt)
        if (!server.start()) return false
        // 媒体与字幕同名同目录（/media/片名.mp4 + /media/片名.srt）：不解析
        // DIDL 字幕声明的接收端（VLC 内核投屏器）会按媒体地址换扩展名猜字幕，
        // 以前媒体是无扩展名的 /media、字幕是 /subtitle.srt，怎么猜都猜不到。
        val baseName = name.substringBeforeLast('.', name).ifBlank { "media" }
        val ext = name.substringAfterLast('.', "").lowercase()
            .filter { it.isLetterOrDigit() }
            .takeIf { it.length in 2..5 } ?: "mp4"
        val encodedBase = android.net.Uri.encode(baseName)
        val mediaUrl = "http://$ip:${server.port}/media/$encodedBase.$ext"
        val subtitleUrl = if (srt != null) "http://$ip:${server.port}/media/$encodedBase.srt" else null
        server.subtitleUrl = subtitleUrl
        android.util.Log.i("MyPlayerCast", "startCast name=$name srt=${srt?.absolutePath} mediaUrl=$mediaUrl subtitleUrl=$subtitleUrl")
        // 先 Stop 再推新流：同设备旧会话、退出时没停干净的孤儿流都先停掉，防双流
        // （画面冻结+声音继续就是旧流没停、新流又起）。Stop 失败不阻断，继续推。
        val oldDevice = castDevice
        val oldServer = castServer
        if (oldDevice != null && oldDevice.avTransportControlUrl != device.avTransportControlUrl) {
            DlnaSoap.stop(oldDevice)
        }
        DlnaSoap.stop(device)
        val ok = DlnaSoap.setUriAndPlay(device, mediaUrl, name, mime, subtitleUrl)
        if (!ok) {
            // 接收端已被 Stop，旧会话不存在了，会话状态一并清掉保持如实
            server.stop()
            oldServer?.stop()
            CastSession.clear()
            return false
        }
        if (oldServer !== server) oldServer?.stop()
        castServer = server
        castDevice = device
        castMediaUrl = mediaUrl
        castSubtitleUrl = subtitleUrl
        castMime = mime
        castPausedAt = null
        castUri = forUri
        castTitle = name
        castPlaying = true
        castPosition = startAt
        position = startAt
        eofNotice = false
        CastSession.generation++
        // 投屏保活：前台服务 + WakeLock/WifiLock，息屏/切后台不断流
        PlaybackControl.castDeviceName = device.name
        PlaybackControl.title = name
        PlaybackControl.isPlaying = true
        startOrUpdatePlaybackService(context)
        if (srt != null) {
            // 8 秒后接收端还没来取字幕 = 它不支持外挂字幕，明说，别让用户干等
            val gen = CastSession.generation
            scope.launch {
                delay(8000)
                if (CastSession.generation == gen && !server.subtitleFetched) {
                    showGestureHint(context.getString(R.string.player_cast_subtitle_unsupported))
                }
            }
        }
        player.setPaused(true); playing = false
        if (startAt > 3f) {
            delay(1200)
            DlnaSoap.seek(device, startAt)
        }
        return true
    }

    suspend fun toggleCastPlay(device: DlnaDevice) {
        if (castPlaying) {
            val sent = DlnaSoap.pause(device)
            delay(600)
            val state = DlnaSoap.transportState(device)
            if (sent && state != "PLAYING") {
                castPlaying = false
            } else {
                // 接收端拒绝/忽略 Pause（如 VLC 内核投屏器）：Stop 兜底停住
                castPausedAt = DlnaSoap.positionInfo(device)?.first ?: castPosition
                castPosition = castPausedAt ?: castPosition
                position = castPosition
                DlnaSoap.stop(device)
                castPlaying = false
            }
        } else {
            val resumeAt = castPausedAt
            if (resumeAt != null) {
                val url = castMediaUrl
                if (url != null && DlnaSoap.setUriAndPlay(device, url, castTitle.ifBlank { displayName }, castMime, castSubtitleUrl)) {
                    castPausedAt = null
                    castPlaying = true
                    if (resumeAt > 3f) { delay(1200); DlnaSoap.seek(device, resumeAt) }
                }
            } else if (DlnaSoap.play(device)) {
                castPlaying = true
            }
        }
    }

    suspend fun disconnectCast(device: DlnaDevice) {
        val resumeAt = castPausedAt ?: DlnaSoap.positionInfo(device)?.first ?: castPosition
        DlnaSoap.stop(device)
        castServer?.stop()
        CastSession.clear()
        PlaybackControl.castDeviceName = ""
        startOrUpdatePlaybackService(context)
        if (resumeAt > 0f) player.seekTo(resumeAt.toDouble())
        player.setPaused(false); playing = true
    }

    // 投屏中每秒问接收端进度并同步进 position：底部进度条/时间/历史都读
    // position，以前轮询只写 castPosition（只显示在顶部投屏条），所以主进度条
    // 一直停在投屏那一刻。key 带 uri：切集后重跑，handleEofOnce 闭包才是新一集的。
    LaunchedEffect(castDevice, uri) {
        val device = castDevice ?: return@LaunchedEffect
        // 播完判定不能只认 STOPPED+结尾3秒：接收端播完常报 NO_MEDIA_PRESENT
        //（VLC 内核投屏器就是这类），位置还会归零，上一轮位置未必在结尾3秒内，
        // 于是电脑断开、手机停在投屏帧不连播。改记本集峰值位置，峰值进结尾
        // 窗口且状态停了就算播完；状态卡在最后一帧不报停的，峰值贴到结尾
        // 连续两轮也算。
        var peakPos = if (castUri == uri) castPosition else 0f
        var receiverDuration = 0f
        var seenPlaying = false
        var lastState: String? = null
        var endStuckPolls = 0
        // 位置上报不靠谱的接收端兜底：按 PLAYING 累计秒数估算已播位置
        val startPeak = peakPos
        var playingSecs = 0f
        while (true) {
            DlnaSoap.positionInfo(device)?.let { (pos, dur) ->
                if (dur > 0f) receiverDuration = dur
                // Pause 兜底 Stop 后接收端位置归零，别把进度条拽回 0。
                if (castPausedAt == null) {
                    if (pos > peakPos) { peakPos = pos; seenPlaying = true }
                    castPosition = pos
                    // 切集跟随完成前 castUri 还是上一集，别把旧位置写进新一集进度条
                    if (!scrubbing && castUri == uri) position = pos
                }
            }
            val state = DlnaSoap.transportState(device)
            if (state != lastState) {
                android.util.Log.i("MyPlayerCast", "transportState $lastState -> $state peak=$peakPos castPos=$castPosition duration=$duration receiverDuration=$receiverDuration")
                lastState = state
            }
            // 时长：接收端报的与本地接近就用接收端的（切集跟随时本地 duration
            // 还可能是上一集的），差太多说明接收端报的不靠谱，用本地的。
            val total = when {
                receiverDuration > 0f && (duration <= 0f ||
                    kotlin.math.abs(receiverDuration - duration) <= maxOf(15f, duration * 0.1f)) -> receiverDuration
                duration > 0f -> duration
                else -> receiverDuration
            }
            val endWindow = minOf(10f, maxOf(3f, total * 0.02f))
            val effectivePeak = maxOf(peakPos, startPeak + playingSecs)
            val nearEnd = total > 0f && effectivePeak >= total - endWindow
            val stopped = state == "STOPPED" || state == "NO_MEDIA_PRESENT"
            when (state) {
                "PLAYING" -> {
                    seenPlaying = true
                    playingSecs += 1f
                    endStuckPolls = 0
                    if (!castPlaying && castPausedAt == null) castPlaying = true
                }
                "PAUSED_PLAYBACK" -> if (castPlaying && !nearEnd) castPlaying = false
            }
            val finished = castPausedAt == null && castUri == uri && seenPlaying && nearEnd &&
                (stopped || (castPlaying && total > 0f && peakPos >= total - 1.5f && state != "PLAYING" && ++endStuckPolls >= 2))
            if (finished) {
                android.util.Log.i("MyPlayerCast", "receiver finished ep peak=$peakPos total=$total state=$state, advance")
                castPlaying = false
                val idx = latestQueue.indexOf(latestUri)
                if (idx >= 0 && idx < latestQueue.lastIndex) {
                    // 跟本地播完一样切下一集，切集跟随把新一集推过去，界面同步
                    handleEofOnce()
                } else {
                    // 最后一集播完：清会话，手机停在结尾，不再假装还连着
                    eofHandledForUri = true
                    eofNotice = true
                    val srv = castServer
                    CastSession.clear()
                    PlaybackControl.castDeviceName = ""
                    startOrUpdatePlaybackService(context)
                    srv?.stop()
                    if (peakPos > 0f) player.seekTo(peakPos.toDouble())
                    position = peakPos
                    playing = false
                    player.setPaused(true)
                    showGestureHint(context.getString(R.string.player_playback_ended))
                }
                break
            }
            if (stopped && castPlaying && castPausedAt == null && castUri == uri && seenPlaying) {
                // 接收端在非结尾处停了（电脑端手动停/断流）：图标如实变未播放，
                // 会话保留，用户可断开续播或重新投屏，不自动切集。
                castPlaying = false
            }
            delay(1000)
        }
    }

    // 切集跟随：投屏中在手机上切上一集/下一集（或接收端播完自动切），
    // 把新一集推给同一设备，手机本地保持暂停。首次进入播放页不算切集：
    // 退出时 Stop 失败保留的会话，重进时不自动开投，界面显示已连接由用户处理。
    var castFollowArmed by remember { mutableStateOf(false) }
    LaunchedEffect(uri) {
        if (!castFollowArmed) {
            castFollowArmed = true
            if (castDevice != null) { playing = false; player.setPaused(true) }
            return@LaunchedEffect
        }
        val device = castDevice ?: return@LaunchedEffect
        if (castUri == uri) return@LaunchedEffect
        player.setPaused(true); playing = false
        position = 0f; castPosition = 0f
        if (!startCast(device, uri, 0f)) {
            showGestureHint(context.getString(R.string.player_cast_failed))
        }
    }

    // 播放历史只在暂停/切歌/退出时写一次，不再每秒重建 JSON 写盘；
    // updated 字段用于按更新时间排序（最新在前），不再是摆设
    val saveHistory = {
        val p = latestPosition
        val d = latestDuration
        if (p > 0f) {
            val prefs = context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE)
            // displayName 异步查回前是数字 ID 兜底名，别拿它覆盖已存的真实文件名
            val historyName = if (displayName.all { it.isDigit() }) {
                readPlaybackHistory(prefs.getString("items", "[]")).firstOrNull { it.uri == uri }?.name
                    ?.takeIf { it.isNotBlank() } ?: displayName
            } else displayName
            prefs.edit().putString("uri", uri).putString("name", historyName)
                .putFloat("position", p).putFloat("duration", d).apply()
            val oldHistory = runCatching { org.json.JSONArray(prefs.getString("items", "[]") ?: "[]") }.getOrDefault(org.json.JSONArray())
            val rest = (0 until oldHistory.length()).mapNotNull { oldHistory.optJSONObject(it) }
                .filter { it.optString("uri") != uri }
                .sortedByDescending { it.optLong("updated", 0L) }
            val newHistory = org.json.JSONArray()
                .put(org.json.JSONObject().put("uri", uri).put("name", historyName).put("position", p).put("duration", d).put("updated", System.currentTimeMillis()))
            rest.take(29).forEach { newHistory.put(it) }
            prefs.edit().putString("items", newHistory.toString()).apply()
        }
    }

    LaunchedEffect(playing) {
        if (playing) eofNotice = false else saveHistory()
    }
    // 后台保活：播放器打开期间前台服务一直跑着（锁屏/切后台不被系统杀）；退出播放器时停掉
    // displayName 必须进 key：它异步查回（S2 挪 IO 后），不进 key 通知标题会停在数字 ID
    LaunchedEffect(playing, uri, displayName) {
        PlaybackControl.title = displayName
        // 投屏中本地是暂停的，通知状态以接收端为准
        PlaybackControl.isPlaying = playing || castPlaying
        startOrUpdatePlaybackService(context)
        onPlayingChanged(playing)
    }
    LaunchedEffect(castDevice, castPlaying) {
        PlaybackControl.castDeviceName = castDevice?.name ?: ""
        PlaybackControl.isPlaying = playing || castPlaying
        if (castDevice != null) startOrUpdatePlaybackService(context)
    }
    // 同上：初始化时 displayName 多半还是数字 ID，mkv/webm 强制软解判断落空；
    // 真实文件名查回后补设一次（一般在加载完成前，解码器切换无感）
    LaunchedEffect(displayName, ready) {
        if (ready && displayName.substringAfterLast('.', "").lowercase() in listOf("mkv", "webm")) {
            player.setProperty("hwdec", "no")
        }
    }
    // Android 13+ 通知权限：只问一次；不授权也能播，只是通知栏看不到控制条
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val prefs = context.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE)
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("notification_permission_asked", false)) {
                prefs.edit().putBoolean("notification_permission_asked", true).apply()
                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    var brightness by remember {
        mutableFloatStateOf(runCatching { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f).coerceIn(0.02f, 1f))
    }

    // 锁屏时：后台播放开着就不暂停（前台服务保活继续播）；关着才暂停，解锁后恢复。
    DisposableEffect(player, context) {
        var resumeAfterUnlock = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        resumeAfterUnlock = latestPlaying && !latestBackgroundAudio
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
        androidx.core.content.ContextCompat.registerReceiver(
            context, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_EXPORTED
        )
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
        // CA 证书包已在 App 启动时后台预拼，这里同步初始化不卡且无竞态
        initState = if (player.initialize(context)) 1 else 2
        if (initState == 1) {
            // 投屏会话在（切集跟随中或退出 Stop 失败保留）：本地从暂停起步，
            // 免得新一集在手机上先出声、跟随推流成功才暂停
            if (CastSession.device.value != null) player.setPaused(true)
            // 播到结尾：JNI 事件循环回调（MpvPlayer.onEofReached，另一侧改造中）
            player.onEofReached = { handleEofOnce() }
            // 通知栏控制回调（前台服务调回这里；退出播放器时在 onDispose 里清掉）
            PlaybackControl.title = displayName
            PlaybackControl.onTogglePause = {
                // 读 PlaybackControl.isPlaying 而不是 latestPlaying：通知栏点按不走重组，
                // latestPlaying 可能还是旧值，图标会跟实际状态反着；isPlaying 是同步改的普通变量。
                val castDev = CastSession.device.value
                if (castDev != null) {
                    // 投屏中通知栏暂停/继续遥控接收端，别把手机本地播放放出来双声
                    scope.launch { toggleCastPlay(castDev) }
                } else {
                    val wasPlaying = PlaybackControl.isPlaying
                    PlaybackControl.isPlaying = !wasPlaying
                    if (wasPlaying) { player.setPaused(true); playing = false } else { player.setPaused(false); playing = true }
                }
            }
            PlaybackControl.onNext = {
                val idx = latestQueue.indexOf(latestUri)
                if (idx >= 0 && idx < latestQueue.lastIndex) latestOnSelectMedia(latestQueue[idx + 1])
            }
            PlaybackControl.onPrev = {
                val idx = latestQueue.indexOf(latestUri)
                if (idx > 0) latestOnSelectMedia(latestQueue[idx - 1])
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
            // 高级画面：HDR / 缩放 / 平滑运动 / 色彩管理 / 截屏（滤镜类的裁剪降噪在 applyVideoFilters 里拼）
            player.setProperty("tone-mapping", prefs.getString("tone-mapping", "auto") ?: "auto")
            player.setProperty("target-peak", prefs.getString("target-peak", "auto") ?: "auto")
            player.setProperty("hdr-compute-peak", prefs.getString("hdr-compute-peak", "no") ?: "no")
            player.setProperty("scale", prefs.getString("scale", "bilinear") ?: "bilinear")
            player.setProperty("dscale", prefs.getString("dscale", "bilinear") ?: "bilinear")
            player.setProperty("cscale", prefs.getString("cscale", "bilinear") ?: "bilinear")
            player.setProperty("sigmoid-upscaling", prefs.getString("sigmoid-upscaling", "no") ?: "no")
            player.setProperty("linear-upscaling", prefs.getString("linear-upscaling", "no") ?: "no")
            player.setProperty("linear-downscaling", prefs.getString("linear-downscaling", "no") ?: "no")
            player.setProperty("correct-downscaling", prefs.getString("correct-downscaling", "no") ?: "no")
            player.setProperty("interpolation", prefs.getString("interpolation", "no") ?: "no")
            player.setProperty("video-sync", prefs.getString("video-sync", "audio") ?: "audio")
            player.setProperty("tscale", prefs.getString("tscale", "oversample") ?: "oversample")
            player.setProperty("video-output-levels", prefs.getString("video-output-levels", "auto") ?: "auto")
            player.setProperty("dither-depth", prefs.getString("dither-depth", "auto") ?: "auto")
            player.setProperty("target-prim", prefs.getString("target-prim", "auto") ?: "auto")
            player.setProperty("target-trc", prefs.getString("target-trc", "auto") ?: "auto")
            player.setProperty("icc-profile-auto", prefs.getString("icc-profile-auto", "no") ?: "no")
            val iccPath = prefs.getString("icc-profile", "") ?: ""
            if (iccPath.isNotBlank() && java.io.File(iccPath).exists()) player.setProperty("icc-profile", iccPath)
            player.setProperty("screenshot-format", prefs.getString("screenshot-format", "png") ?: "png")
            player.setProperty("screenshot-jpeg-quality", prefs.getString("screenshot-jpeg-quality", "90") ?: "90")
            player.setProperty("screenshot-png-compression", prefs.getString("screenshot-png-compression", "7") ?: "7")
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
            // 字幕更多样式
            player.setProperty("sub-font", prefs.getString("sub-font", "") ?: "")
            player.setProperty("sub-shadow-offset", prefs.getString("sub-shadow-offset", "0") ?: "0")
            player.setProperty("sub-shadow-color", prefs.getString("sub-shadow-color", "#000000") ?: "#000000")
            player.setProperty("sub-back-color", prefs.getString("sub-back-color", "#00000000") ?: "#00000000")
            player.setProperty("sub-margin-x", prefs.getString("sub-margin-x", "25") ?: "25")
            player.setProperty("sub-margin-y", prefs.getString("sub-margin-y", "22") ?: "22")
            player.setProperty("sub-align-x", prefs.getString("sub-align-x", "center") ?: "center")
            player.setProperty("sub-align-y", prefs.getString("sub-align-y", "bottom") ?: "bottom")
            player.setProperty("sub-justify", prefs.getString("sub-justify", "auto") ?: "auto")
            player.setProperty("sub-blur", prefs.getString("sub-blur", "0") ?: "0")
            player.setProperty("sub-spacing", prefs.getString("sub-spacing", "0") ?: "0")
            player.setProperty("secondary-sid", prefs.getString("secondary-sid", "no") ?: "no")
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
        onDispose {
            player.onEofReached = null; player.onFileLoaded = null; onBackgroundAudioChanged(false); saveHistory(); player.release()
            // 切集时这个 onDispose 也跑：投屏中停服务会和重启动竞态、保活失效，
            // 投屏还在就只清本地回调，服务留着保活推流
            if (CastSession.device.value == null) {
                PlaybackControl.clear(); stopPlaybackService(context)
            } else {
                PlaybackControl.onTogglePause = null; PlaybackControl.onNext = null; PlaybackControl.onPrev = null
            }
        }
    }

    // 同名字幕自动加载：切到新视频后，在后台扫已设的字幕文件夹，找到同名的就自动加载（只加载一个；中途手动关掉不会再加回来）
    LaunchedEffect(uri) {
        if (!readSubtitleAutoLoad(context)) return@LaunchedEffect
        val folders = readSubtitleFolderUris(context)
        if (folders.isEmpty()) return@LaunchedEffect
        // 等视频真正加载完再加字幕：固定等 1.2 秒时，大文件还没加载好，
        // sub-add 会被 mpv 拒掉且静默失败（手动选能成就是因为那时已加载完）。
        val loaded = withTimeoutOrNull(30_000L) {
            androidx.compose.runtime.snapshotFlow { fileLoaded }.first { it }
        } ?: false
        if (!loaded) return@LaunchedEffect
        if (externalSubtitleName.isNotBlank()) return@LaunchedEffect
        // 不能用这里捕获的 videoBaseName：它是在 displayName 异步查询完成前算的，
        // content:// 地址时只是末尾的数字 ID（如 1017447），拿它匹配永远找不到同名字幕。
        // 手动选字幕能成，是因为选字幕窗口打开时重新算了 videoBaseName。
        val baseName = withContext(Dispatchers.IO) {
            val resolved = runCatching {
                context.contentResolver.query(android.net.Uri.parse(uri), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()?.removeSuffix(".myhide")
            val name = if (!resolved.isNullOrBlank()) resolved else displayName
            name.substringBeforeLast('.', name)
        }
        val match = withContext(Dispatchers.IO) {
            findBestSubtitleMatch(listSubtitleFiles(context, folders), baseName)
        }
        if (match == null) return@LaunchedEffect
        if (externalSubtitleName.isNotBlank()) return@LaunchedEffect
        loadExternalSubtitle(match.uri, match.name, silent = true)
    }

    // 选字幕窗口打开时（或切歌后）列出已设文件夹里的全部字幕，同名排前面
    LaunchedEffect(subtitleFilePickerMode, uri, videoBaseName) {
        if (!subtitleFilePickerMode) { subtitleFiles = null; return@LaunchedEffect }
        subtitleFiles = withContext(Dispatchers.IO) {
            sortSubtitleFiles(listSubtitleFiles(context, readSubtitleFolderUris(context)), videoBaseName)
        }
    }

    // 切歌（uri 变化）不重置屏幕方向：只在彻底退出播放器时才恢复系统方向
    DisposableEffect(Unit) {
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    // 加载超时判定：20 秒还没拿到时长，判定加载失败并显示 mpv 错误
    LaunchedEffect(uri) {
        // 切集清零：否则进度条/时长残留上一集，加载失败判定也失效
        position = 0f
        duration = 0f
        delay(20_000)
        if (!fileLoaded) loadFailed = true
    }

    LaunchedEffect(ready, surfaceReady, uri) {
        if (ready && surfaceReady && !mediaLoadStarted) {
            mediaLoadStarted = true
            // 先注册回调再发起加载，避免较快加载的本地文件错过 FILE_LOADED。
            player.onFileLoaded = { fileLoaded = true }
            player.play(uri)
            if (castDevice != null) { player.setPaused(true); playing = false }
        }
        var lastPersistMs = 0L
        var lastReportedAspect = 0f
        var tick = 0
        var wasEof = false
        val isNetworkSource = uri.startsWith("http://", ignoreCase = true) ||
            uri.startsWith("https://", ignoreCase = true) ||
            uri.startsWith("ftp://", ignoreCase = true)
        while (initState == 1) {
            val d = player.duration()
            val p = player.timePosition()
            if (d > 0.0) {
                duration = d.toFloat()
                loadFailed = false
            }
            // Local files cannot be waiting on a network cache; skip this JNI property read.
            buffering = isNetworkSource && player.stringProperty("paused-for-cache") == "yes"
            bufferingPercent = if (buffering) player.numericProperty("cache-buffering-state").toInt().coerceIn(0, 100) else 0
            if (p >= 0.0) {
                // 拖进度条期间不覆盖滑块位置，否则每秒被轮询拽回去；
                // 投屏中 position 由接收端轮询喂（见投屏轮询），mpv 是暂停的别覆盖
                if (!scrubbing && castDevice == null) position = p.toFloat().coerceAtMost(duration)
                // 播放进度每 5 秒落盘一次，不再每秒写 SharedPreferences
                val now = System.currentTimeMillis()
                if (now - lastPersistMs >= 5000L) {
                    lastPersistMs = now
                    val persistEdit = context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE).edit()
                        .putString("uri", uri).putFloat("position", if (castDevice != null) castPosition else p.toFloat())
                    if (!displayName.all { it.isDigit() }) persistEdit.putString("name", displayName)
                    persistEdit
                        .putFloat("duration", if (d > 0.0) d.toFloat() else duration).apply()
                }
            }
            // keep-open=yes 时播到结尾不发 END_FILE 事件，改看 eof-reached 属性翻边（和 onEofReached 里的切歌逻辑一样）；
            // eof-reached 是开关型属性，按字符串读 yes/no，按数字读 mpv 返回错误，翻边永远触发不了
            val eof = player.stringProperty("eof-reached") == "yes"
            if (eof && !wasEof) handleEofOnce()
            wasEof = eof
            // aspect 决定画面尺寸与 PiP 比例，必须每轮读（变化时才回调出去）；
            // 其余数值属性只在信息面板打开时读
            val aspect = player.videoAspect()
            if (aspect.isFinite() && aspect in 0.3..3.0) {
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
            if (castDevice == null && abStart >= 0f && abEnd > abStart && position >= abEnd) player.seekTo(abStart.toDouble())
            // 定时倒计时显示：每秒刷新剩余秒数
            if (timerActive && timerEndMs > 0L) {
                timerRemainingSec = ((timerEndMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L).toInt()
            }
            // 前几秒快轮询尽快拿到真实比例，之后恢复每秒
            delay(if (tick <= 15) 200 else 1000)
        }
    }

    LaunchedEffect(ready, surfaceReady, uri) {
        if (ready && surfaceReady && !resumeApplied) {
            // 断点续播等待 FILE_LOADED，但不阻塞下方的播放状态/缓冲轮询。
            val resumeAtSec = if (resumePositionMs > 0L) {
                resumePositionMs / 1000f
            } else {
                val recent = context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE)
                // 不只认最近一条：播放记录里有这个 uri 就续播（列表打开也一样）；
                // 最近一条每 5 秒落盘、比记录新，是它时优先用它
                val item = readPlaybackHistory(recent.getString("items", "[]")).firstOrNull { it.uri == uri }
                val isRecent = recent.getString("uri", null) == uri
                val savedPosition = if (isRecent) recent.getFloat("position", 0f) else item?.position ?: 0f
                val savedDuration = if (isRecent) recent.getFloat("duration", 0f) else item?.duration ?: 0f
                // 已播到结尾附近的不续，免得打开就触发播完切下一集
                if (savedDuration > 0f && savedPosition >= savedDuration - 10f) 0f else savedPosition
            }
            if (resumeAtSec > 5f) {
                val loaded = withTimeoutOrNull(30_000L) {
                    androidx.compose.runtime.snapshotFlow { fileLoaded }.first { it }
                } ?: false
                if (loaded) player.seekTo(resumeAtSec.toDouble())
            }
            resumeApplied = true
        }
    }

    LaunchedEffect(controlsVisible, playing, infoPanelVisible, moreExpanded, scrubbing, castDialogVisible) {
        // 拖进度条期间不自动隐藏，否则松手事件丢了、预览框会赖在画面上
        // 投屏弹窗开着也不自动隐藏：弹窗独立于控制层（见下方），控制栏别在弹窗底下消失
        if (controlsVisible && playing && !infoPanelVisible && !moreExpanded && !scrubbing && !castDialogVisible) {
            delay(4500)
            controlsVisible = false
        }
    }
    // 保险：控制栏一旦隐藏，清掉拖动状态，预览框不残留
    LaunchedEffect(controlsVisible) {
        if (!controlsVisible && scrubbing) {
            scrubbing = false
            scrubPreviewTime = -1f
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
        // S-07：查询文件大小也是 Binder 调用，挪到 IO 线程
        fileSize = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.query(android.net.Uri.parse(uri), arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getLong(cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)) else -1L
                } ?: -1L
            }.getOrDefault(-1L)
        }
    }

    LaunchedEffect(timerActive, timerMinutes) { if (timerActive && timerMinutes > 0) { delay(timerMinutes * 60_000L); player.setPaused(true); playing = false; timerActive = false; timerMinutes = 0; timerEndMs = 0L; timerRemainingSec = 0 } }

    // 切歌回到适应比例（新视频的 keepaspect/override 由初始化恢复默认）
    LaunchedEffect(uri) { aspectMode = 0; videoZoom = 0f; videoPanX = 0f; videoPanY = 0f }
    LaunchedEffect(backgroundAudio) { onBackgroundAudioChanged(backgroundAudio) }

    // 手势层挂在最外层全屏容器上（原来挂在视频 Surface 上，黑边区域收不到手势）。
    // 两个 pointerInput 的顺序有讲究：拖拽在链上位于点按内侧，主流程（Main）先跑到拖拽，
    // 此时 down 是否被消费只反映子控件（按钮/进度条）；点按随后才消费 down。
    // 所以拖拽层用 down.isConsumed 判断手势是否落在子控件上，落在控件上就让给控件。
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).clipToBounds()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { if (!latestLocked) controlsVisible = !controlsVisible },
                    onDoubleTap = {
                        if (!latestLocked) {
                            playing = !playing
                            player.setPaused(!playing)
                        }
                    },
                    // 长按倍速：按住加速到自选倍速，松手/取消恢复正常倍速；暂停时不触发
                    onLongPress = {
                        if (!latestLocked && latestPlaying && !longPressBoosting) {
                            longPressBoosting = true
                            player.setProperty("speed", latestLongPressSpeed)
                            showGestureHint(latestLongPressSpeed.removeSuffix(".0") + "× " + context.getString(R.string.player_speed_playing), HINT_KIND_SPEED)
                        }
                    },
                    onPress = {
                        tryAwaitRelease()
                        if (longPressBoosting) {
                            longPressBoosting = false
                            player.setProperty("speed", latestSpeedLabel)
                            showGestureHint("")
                        }
                    }
                )
            }
            .pointerInput(uri, leftHanded) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 锁屏时拖拽层（上下滑音量/亮度、横滑快进、双指缩放）全部不响应
                    if (latestLocked) return@awaitEachGesture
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
                            // 双指缩放接管：取消长按倍速
                            if (longPressBoosting) {
                                longPressBoosting = false
                                player.setProperty("speed", latestSpeedLabel)
                                showGestureHint("")
                            }
                            multi = true
                            mode = 3
                            val a = pressed[0].position
                            val b = pressed[1].position
                            val centroid = (a + b) / 2f
                            val distance = (a - b).getDistance().coerceAtLeast(1f)
                            if (previousDistance > 0f) {
                                val factor = distance / previousDistance
                                localZoom = (localZoom + kotlin.math.ln(factor.toDouble()).div(kotlin.math.ln(2.0)).toFloat()).coerceIn(-1f, 2f)
                                // 平移按容器比例累计；上限是放大后画面超出容器的部分，
                                // 没放大（或缩小）时上限为 0，平移自动回中。
                                val zoomFactor = kotlin.math.exp(localZoom * kotlin.math.ln(2f))
                                val containerAspectPx = size.width.toFloat() / size.height.toFloat()
                                val videoAspect = if (videoAspect > 0f) videoAspect else containerAspectPx
                                val baseWidthPx: Float
                                val baseHeightPx: Float
                                when (aspectMode) {
                                    1 -> { baseWidthPx = size.width.toFloat(); baseHeightPx = size.height.toFloat() }
                                    2 -> if (containerAspectPx > videoAspect) { baseWidthPx = size.width.toFloat(); baseHeightPx = size.width / videoAspect } else { baseHeightPx = size.height.toFloat(); baseWidthPx = size.height * videoAspect }
                                    3 -> if (videoWidth > 0 && videoHeight > 0) { baseWidthPx = videoWidth.toFloat(); baseHeightPx = videoHeight.toFloat() } else if (containerAspectPx > videoAspect) { baseHeightPx = size.height.toFloat(); baseWidthPx = size.height * videoAspect } else { baseWidthPx = size.width.toFloat(); baseHeightPx = size.width / videoAspect }
                                    else -> if (containerAspectPx > videoAspect) { baseHeightPx = size.height.toFloat(); baseWidthPx = size.height * videoAspect } else { baseWidthPx = size.width.toFloat(); baseHeightPx = size.width / videoAspect }
                                }
                                val maxPanX = ((baseWidthPx * zoomFactor - size.width) / 2f / size.width).coerceIn(0f, 2f)
                                val maxPanY = ((baseHeightPx * zoomFactor - size.height) / 2f / size.height).coerceIn(0f, 2f)
                                localPanX = (localPanX + (centroid.x - previousCentroid.x) / size.width).coerceIn(-maxPanX, maxPanX)
                                localPanY = (localPanY + (centroid.y - previousCentroid.y) / size.height).coerceIn(-maxPanY, maxPanY)
                                // 实时写回状态：画面框尺寸/偏移由状态驱动，mpv 剩余缩放由下面的 LaunchedEffect 下发
                                videoZoom = localZoom
                                videoPanX = localPanX
                                videoPanY = localPanY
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
                                if (mode == 1) scrubPreviewBitmap = null
                                // 开始拖动：取消长按倍速，转成拖动手势
                                if (longPressBoosting) {
                                    longPressBoosting = false
                                    player.setProperty("speed", latestSpeedLabel)
                                    showGestureHint("")
                                }
                            }
                            if (mode == 1) {
                                dragOffset += delta.x / size.width * 60f
                                seekPreview = (latestPosition + dragOffset).coerceIn(0f, latestDuration)
                                showGestureHint((if (dragOffset >= 0f) context.getString(R.string.player_seek_forward) else context.getString(R.string.player_seek_backward)) + " " + formatTime(seekPreview), HINT_KIND_SEEK)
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
                                    showGestureHint("☀ ${(brightness * 100).toInt()}%")
                                } else {
                                    val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                    val next = (initialVolume - total.y / size.height * maxVolume * 1.5f).toInt().coerceIn(0, maxVolume)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                    showGestureHint("🔊 ${(next * 100f / maxVolume.coerceAtLeast(1)).toInt()}%")
                                }
                                gestureHintToken++
                                change.consume()
                            }
                            last = change.position
                        }
                    } while (event.changes.any { it.pressed })
                    // S-01：横滑快进可能被双指缩放中途接管（mode 被改写成 3），收尾不能只看
                    // !multi && mode == 1——否则 dragOffset/seekPreview 残留：预览框与提示常驻、
                    // 抽帧协程永久空转、下次拖动从脏值起跳。只要拖动预览出现过就在此落定并复位。
                    if (seekPreview >= 0f) {
                        if (dragOffset != 0f) {
                            val target = (latestPosition + dragOffset).coerceIn(0f, latestDuration)
                            val castDev = latestCastDevice
                            if (castDev != null) {
                                castPosition = target; position = target
                                scope.launch { DlnaSoap.seek(castDev, target) }
                            } else {
                                player.seekTo(target.toDouble())
                            }
                        }
                        dragOffset = 0f
                        seekPreview = -1f
                        showGestureHint("")
                    }
                    // 竖滑松手（含被双指缩放接管）：重启音量/亮度提示的消失计时，
                    // 松手后 850ms 必清，不再依赖下一次调节来刷新掉。
                    if (gestureHint.startsWith("🔊") || gestureHint.startsWith("☀")) gestureHintToken++
                    if (multi) {
                        videoZoom = localZoom
                        videoPanX = localPanX
                        videoPanY = localPanY
                    }
                }
            }
    ) {
        val containerAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 16f / 9f
        val effectiveAspect = if (videoAspect > 0f) videoAspect else containerAspect
        val fittedWidth = if (containerAspect > effectiveAspect) maxHeight * effectiveAspect else maxWidth
        val fittedHeight = if (containerAspect > effectiveAspect) maxHeight else maxWidth / effectiveAspect
        // Round-2 画面比例循环：0=适应（黑边），1=拉伸填满，2=裁剪填满（超出的部分由外层 clipToBounds 裁掉），3=100% 原分辨率（视频像素 1:1，超出的部分裁掉）
        // 注意：BoxWithConstraintsScope 里没有 density，要用 LocalDensity.current
        val localDensity = LocalDensity.current
        val nativeWidthDp = if (videoWidth > 0) (videoWidth / localDensity.density).dp else fittedWidth
        val nativeHeightDp = if (videoHeight > 0) (videoHeight / localDensity.density).dp else fittedHeight
        val videoBoxWidth = when (aspectMode) {
            1 -> maxWidth
            2 -> if (containerAspect > effectiveAspect) maxWidth else maxHeight * effectiveAspect
            3 -> nativeWidthDp
            else -> fittedWidth
        }
        val videoBoxHeight = when (aspectMode) {
            1 -> maxHeight
            2 -> if (containerAspect > effectiveAspect) maxWidth / effectiveAspect else maxHeight
            3 -> nativeHeightDp
            else -> fittedHeight
        }
        // 捏合缩放：画面框先跟着一起长（吃掉黑边），长到盖满容器后，
        // 剩余倍数和平移交给 mpv 内部缩放，总倍数/总偏移与手势一致。
        val zoomFactor = kotlin.math.exp(videoZoom * kotlin.math.ln(2f))
        val fillScale = maxOf(maxWidth / videoBoxWidth, maxHeight / videoBoxHeight).coerceAtLeast(1f)
        val boxScale = if (zoomFactor < 1f) zoomFactor else minOf(zoomFactor, fillScale)
        val effectiveBoxWidth = videoBoxWidth * boxScale
        val effectiveBoxHeight = videoBoxHeight * boxScale
        val maxBoxOffsetFracX = ((effectiveBoxWidth - maxWidth) / 2f / maxWidth).coerceAtLeast(0f)
        val maxBoxOffsetFracY = ((effectiveBoxHeight - maxHeight) / 2f / maxHeight).coerceAtLeast(0f)
        val boxOffsetFracX = videoPanX.coerceIn(-maxBoxOffsetFracX, maxBoxOffsetFracX)
        val boxOffsetFracY = videoPanY.coerceIn(-maxBoxOffsetFracY, maxBoxOffsetFracY)
        val mpvZoom = videoZoom - kotlin.math.ln(boxScale) / kotlin.math.ln(2f)
        // mpv 的 video-pan 以画面框宽/高的一半为单位，剩余偏移要换算到这个单位
        val mpvPanX = (maxWidth * ((videoPanX - boxOffsetFracX) * 2f) / effectiveBoxWidth).coerceIn(-1f, 1f)
        val mpvPanY = (maxHeight * ((videoPanY - boxOffsetFracY) * 2f) / effectiveBoxHeight).coerceIn(-1f, 1f)
        // Surface 缓冲尺寸固定（不随缩放变）：缩放只改 View 大小、由合成器拉伸图层，
        // 不触发 surfaceChanged 重绑，避免捏合时闪黑。缓冲按基准框放大到约 400 万像素封顶，
        // 保证放大后不糊；基准框本身已很大时就用基准尺寸。
        val baseWidthPx = videoBoxWidth.value * localDensity.density
        val baseHeightPx = videoBoxHeight.value * localDensity.density
        val bufferScale = maxOf(1f, minOf(2f, kotlin.math.sqrt(4_000_000f / (baseWidthPx * baseHeightPx).coerceAtLeast(1f))))
        val bufferWidthPx = (baseWidthPx * bufferScale).toInt().coerceAtLeast(1)
        val bufferHeightPx = (baseHeightPx * bufferScale).toInt().coerceAtLeast(1)
        LaunchedEffect(uri, initialAspect) {
            // 切歌瞬间按媒体库宽高直接更新 PiP 小窗比例，不等轮询
            if (initialAspect > 0f && android.os.Build.VERSION.SDK_INT >= 26) {
                onVideoAspectChanged(android.util.Rational((initialAspect * 1000).toInt(), 1000))
            }
        }
        LaunchedEffect(videoAspect) {
            // 比例变化时逼 mpv 按新比例重绘，不等手指碰画面
            if (videoAspect > 0f) {
                player.setProperty("keepaspect", "no")
                player.setProperty("keepaspect", "yes")
            }
        }
        LaunchedEffect(mpvZoom, mpvPanX, mpvPanY) {
            player.setProperty("video-zoom", mpvZoom.toString())
            player.setProperty("video-pan-x", mpvPanX.toString())
            player.setProperty("video-pan-y", mpvPanY.toString())
        }
        key(uri) { AndroidView(
            // 必须用 requiredSize：size 会被父容器约束卡住，框长不过屏幕，
            // 竖屏时宽度卡死、mpv 又在框内留黑边，等于没放大。超出部分由外层 clipToBounds 裁掉。
            modifier = Modifier.requiredSize(effectiveBoxWidth, effectiveBoxHeight).align(Alignment.Center)
                .offset(x = maxWidth * boxOffsetFracX, y = maxHeight * boxOffsetFracY),
            factory = { ctx ->
                SurfaceView(ctx).also { view ->
                    surfaceViewRef = view
                    view.holder.addCallback(object : SurfaceHolder.Callback {
                        private var lastWidth = 0
                        private var lastHeight = 0

                        override fun surfaceCreated(holder: SurfaceHolder) {
                            surfaceReady = true
                            lastWidth = holder.surfaceFrame.width()
                            lastHeight = holder.surfaceFrame.height()
                            if (holder.surface.isValid) {
                                currentSurface = holder.surface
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
                                currentSurface = holder.surface
                                // PiP 内尺寸变化不重绑，避免闪黑；全屏/转屏才重绑刷新
                                if (!((activity as? MainActivity)?.pipMode ?: false)) {
                                    player.setSurface(holder.surface)
                                }
                            }
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            surfaceReady = false
                            currentSurface = null
                            lastWidth = 0
                            lastHeight = 0
                            player.setSurface(null)
                        }
                    })
                }
            },
            update = { view ->
                // 只在基准框变化（切视频/转屏/换比例）时改缓冲尺寸；捏合缩放不改，不闪黑
                val frame = view.holder.surfaceFrame
                if (!pipMode) {
                    if (frame.width() != bufferWidthPx || frame.height() != bufferHeightPx) {
                        view.holder.setFixedSize(bufferWidthPx, bufferHeightPx)
                    }
                    val rect = android.graphics.Rect()
                    if (view.getGlobalVisibleRect(rect) && !rect.isEmpty) {
                        (activity as? MainActivity)?.pipSourceRectHint = rect
                    }
                }
            }
        ) }

        if (gestureHint.isNotBlank()) {
            Column(
                Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.68f), RoundedCornerShape(18.dp)).padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (seekPreview >= 0f) {
                    val bitmap = scrubPreviewBitmap
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.width(220.dp).aspectRatio(videoAspect.coerceIn(0.5f, 2.4f)).clip(RoundedCornerShape(10.dp))
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                }
                Text(gestureHint, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                if (seekPreview >= 0f) {
                    Spacer(Modifier.height(10.dp))
                    // 细线进度条，与底部同款：3dp 线 + 主题色已播部分 + 小竖条滑块
                    val seekFrac = if (duration > 0f) (seekPreview / duration).coerceIn(0f, 1f) else 0f
                    Box(Modifier.width(220.dp).height(14.dp), contentAlignment = Alignment.CenterStart) {
                        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .42f)))
                        Box(Modifier.fillMaxWidth(seekFrac).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Accent))
                        Box(
                            Modifier.fillMaxWidth(seekFrac).height(14.dp),
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            Box(Modifier.size(4.dp, 14.dp).background(Accent, RoundedCornerShape(2.dp)))
                        }
                    }
                    Text("${formatTime(seekPreview)} / ${formatTime(duration)}", color = Color.White, fontSize = 12.sp)
                }
            }
        }

        // 进度条拖动预览图：跟随滑块位置，抽不到帧时只显示时间
        if (scrubbing && controlsVisible && duration > 0f) {
            val previewFrac = (scrubPreviewTime / duration).coerceIn(0f, 1f)
            val previewWidth = 168.dp
            val previewOffsetX = ((maxWidth - previewWidth - 16.dp) * previewFrac).coerceIn(8.dp, maxWidth - previewWidth - 8.dp)
            Column(
                Modifier.align(Alignment.BottomStart).offset(x = previewOffsetX, y = (-118).dp)
                    .width(previewWidth)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val bitmap = scrubPreviewBitmap
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(videoAspect.coerceIn(0.5f, 2.4f)).clip(RoundedCornerShape(7.dp))
                    )
                } else {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(videoAspect.coerceIn(0.5f, 2.4f))
                            .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(7.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(stringResource(R.string.player_preview), color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                    }
                }
                Text(formatTime(scrubPreviewTime), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (controlsVisible && !pipMode && !locked) {
            // Floating, glass-style controls inspired by the supplied reference.
            Box(Modifier.fillMaxSize()) {
                // 左上：平时三颗按钮（倍速/旋转/更多）；点 › 就在同一排展开成一排图标+文字选项（横竖屏一样，像参考图那排），5 秒后自动收回
                val topRowScroll = rememberScrollState()
                Row(
                    Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 86.dp).fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp).horizontalScroll(topRowScroll),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    if (!moreExpanded) {
                        FloatingPlayerButton("${speedLabel.removeSuffix(".0")}×", stringResource(R.string.player_speed)) { activeTool = TOOL_SPEED }
                        FloatingPlayerButton("▱", stringResource(R.string.player_rotate)) {
                            landscape = !landscape
                            activity?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        }
                        FloatingPlayerButton("›", stringResource(R.string.player_more)) { moreExpanded = true }
                    } else {
                        TopRowItem("‹", stringResource(R.string.player_collapse), "") { moreExpanded = false; moreSub = null }
                        when (moreSub) {
                            MORE_SUB_TIMER -> {
                                TopRowItem("‹", stringResource(R.string.player_back), "") { moreSub = null }
                                listOf(5, 10, 15, 30, 45, 60, 90).forEach { mins ->
                                    TopRowItem("◷", context.getString(R.string.player_stop_after_minutes, mins), "") {
                                        timerMinutes = mins; timerActive = true
                                        timerEndMs = System.currentTimeMillis() + mins * 60_000L
                                        timerRemainingSec = mins * 60
                                        moreSub = null
                                    }
                                }
                                TopRowItem("✕", stringResource(R.string.player_cancel_timer), "") {
                                    timerActive = false; timerMinutes = 0; timerEndMs = 0L; timerRemainingSec = 0; moreSub = null
                                }
                            }
                            else -> {
                                TopRowItem("${speedLabel.removeSuffix(".0")}×", stringResource(R.string.player_speed_label), "") { activeTool = TOOL_SPEED }
                                TopRowItem("↻", stringResource(R.string.player_loop), if (loopEnabled) stringResource(R.string.player_on) else stringResource(R.string.player_off)) {
                                    loopEnabled = !loopEnabled
                                    player.setProperty("loop-file", if (loopEnabled) "inf" else "no")
                                }
                                TopRowItem("◷", stringResource(R.string.player_timer), if (timerActive) stringResource(R.string.player_minutes_remaining, timerRemainingSec / 60) else stringResource(R.string.player_not_set)) {
                                    moreSub = if (moreSub == MORE_SUB_TIMER) null else MORE_SUB_TIMER
                                }
                                TopRowItem("A⇄B", stringResource(R.string.player_ab_repeat), if (abEnd >= 0f) stringResource(R.string.player_enabled) else if (abStart >= 0f) stringResource(R.string.player_point_a_set_state) else stringResource(R.string.player_not_set)) {
                                    when {
                                        abEnd >= 0f -> {
                                            abStart = -1f; abEnd = -1f
                                            player.setProperty("ab-loop-a", "no")
                                            player.setProperty("ab-loop-b", "no")
                                            showGestureHint(context.getString(R.string.player_ab_loop_cancelled))
                                        }
                                        abStart >= 0f -> {
                                            abEnd = position.coerceAtLeast(abStart + 0.5f)
                                            player.setProperty("ab-loop-a", abStart.toString())
                                            player.setProperty("ab-loop-b", abEnd.toString())
                                            showGestureHint(context.getString(R.string.player_ab_loop_enabled))
                                        }
                                        else -> { abStart = position; showGestureHint(context.getString(R.string.player_point_a_set)) }
                                    }
                                }
                                TopRowItem("▣", stringResource(R.string.player_screenshot), "") { takeScreenshot() }
                                TopRowItem("♪", stringResource(R.string.player_background_playback), if (backgroundAudio) stringResource(R.string.player_on) else stringResource(R.string.player_off)) {
                                    backgroundAudio = !backgroundAudio
                                    player.setProperty("vid", if (backgroundAudio) "no" else "auto")
                                }
                                TopRowItem("▱", stringResource(R.string.player_rotate_screen), if (landscape) stringResource(R.string.player_landscape) else stringResource(R.string.player_portrait)) {
                                    landscape = !landscape
                                    activity?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                }
                                TopRowItem("⇄", stringResource(R.string.player_switch_handedness), if (leftHanded) stringResource(R.string.player_left_handed) else stringResource(R.string.player_right_handed)) { leftHanded = !leftHanded }
                                TopRowItem("◁▷", stringResource(R.string.player_flip_horizontal), if (flipH) stringResource(R.string.player_on) else stringResource(R.string.player_off)) { flipH = !flipH; applyVideoFilters() }
                                TopRowItem("△▽", stringResource(R.string.player_flip_vertical), if (flipV) stringResource(R.string.player_on) else stringResource(R.string.player_off)) { flipV = !flipV; applyVideoFilters() }
                            }
                        }
                    }
                }

                Row(
                    Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FloatingPlayerButton("ⓘ", stringResource(R.string.player_video_info)) { infoPanelVisible = !infoPanelVisible; controlsVisible = true }
                    FloatingPlayerButton("◐", stringResource(R.string.player_picture)) { pictureSettingsVisible = true; controlsVisible = true }
                    FloatingPlayerButton("♫", stringResource(R.string.player_audio)) { activeTool = TOOL_AUDIO }
                    FloatingPlayerButton("▤", stringResource(R.string.player_subtitles)) { subtitleSettingsVisible = true; controlsVisible = true }
                    FloatingPlayerButton("📡", stringResource(R.string.player_cast)) {
                        controlsVisible = true
                        // 已连接时也能打开：换设备/重新投屏，startCast 会先 Stop 旧流
                        castDialogVisible = true
                        castDevices = emptyList()
                        castSearching = true
                        castMessage = ""
                        scope.launch {
                            DlnaDiscovery.search(context) { device ->
                                if (castDevices.none { it.avTransportControlUrl == device.avTransportControlUrl }) {
                                    castDevices = castDevices + device
                                }
                            }
                            castSearching = false
                        }
                    }
                    FloatingPlayerButton("🔒", stringResource(R.string.player_lock_screen)) {
                        locked = true
                        controlsVisible = false
                        moreExpanded = false; moreSub = null
                        infoPanelVisible = false; subtitleSettingsVisible = false; castDialogVisible = false
                        pictureSettingsVisible = false; activeTool = null
                    }
                }


                // 投屏中控制条：设备名、电视进度、暂停/继续、断开（回到手机进度）
                castDevice?.let { device ->
                    Row(
                        Modifier.align(Alignment.TopCenter).padding(top = 64.dp)
                            .clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("📡 ${device.name}  ${formatTime(castPosition)} / ${formatTime(duration)}", color = Color.White, fontSize = 13.sp)
                        Text(
                            if (castPlaying) "⏸" else "▶", color = Color.White, fontSize = 18.sp,
                            modifier = Modifier.clickable {
                                scope.launch { toggleCastPlay(device) }
                            }.padding(4.dp)
                        )
                        Text(
                            stringResource(R.string.player_cast_stop), color = Color.White, fontSize = 13.sp,
                            modifier = Modifier.clickable {
                                scope.launch { disconnectCast(device) }
                            }.padding(4.dp)
                        )
                    }
                }

                if (initState == 2) {
                    Text(stringResource(R.string.player_libmpv_init_failed), color = Color.White,
                        modifier = Modifier.align(Alignment.Center).padding(12.dp))
                } else if (initState == 0) {
                    Text(stringResource(R.string.player_initializing), color = Color.White,
                        modifier = Modifier.align(Alignment.Center).padding(12.dp))
                }

                if (eofNotice) {
                    Text(stringResource(R.string.player_playback_ended), color = Color.White,
                        modifier = Modifier.align(Alignment.Center).padding(12.dp))
                }

                // 加载/缓冲/失败提示：不再黑屏干等
                if (loadFailed && duration <= 0f) {
                    Column(
                        Modifier.align(Alignment.Center)
                            .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 22.dp, vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(stringResource(R.string.player_load_failed), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        val error = player.lastError()
                        if (error.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(error, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.player_load_failed_hint), color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                    }
                } else if (ready && duration <= 0f) {
                    Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = Color.White)
                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.player_loading), color = Color.White, fontSize = 14.sp)
                    }
                } else if (buffering) {
                    Column(
                        Modifier.align(Alignment.Center)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = Color.White)
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.player_buffering_percent, bufferingPercent), color = Color.White, fontSize = 13.sp)
                    }
                }

                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    // 播放控制（上一曲/播放暂停/下一曲）在时间线上方
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val queueIndex = queue.indexOf(uri)
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            Text("◀|", color = Color.White, fontSize = 25.sp,
                                modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = .45f)).clickable(enabled = queueIndex > 0) { onSelectMedia(queue[queueIndex - 1]) }.padding(12.dp))
                        }
                        Box(Modifier.size(62.dp).background(Color.Black.copy(alpha = .38f), CircleShape)
                            .clickable {
                                val castDev = castDevice
                                if (castDev != null) scope.launch { toggleCastPlay(castDev) }
                                else { playing = !playing; player.setPaused(!playing) }
                            }, contentAlignment = Alignment.Center) {
                            Text(if (if (castDevice != null) castPlaying else playing) "Ⅱ" else "▶", color = Color.White, fontSize = 29.sp)
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            Text("|▶", color = Color.White, fontSize = 25.sp,
                                modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = .45f)).clickable(enabled = queueIndex >= 0 && queueIndex < queue.lastIndex) { onSelectMedia(queue[queueIndex + 1]) }.padding(12.dp))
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
                                Box(Modifier.fillMaxWidth(progressFrac).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Accent)) {
                                    Box(Modifier.size(4.dp, 14.dp).align(Alignment.CenterEnd).background(Accent, RoundedCornerShape(2.dp)))
                                }
                            }
                            Slider(
                                value = if (duration > 0f) position.coerceIn(0f, duration) else 0f,
                                onValueChange = { if (!scrubbing) scrubPreviewBitmap = null; position = it; scrubbing = true; scrubPreviewTime = it },
                                onValueChangeFinished = {
                                    val castDev = castDevice
                                    if (castDev != null) {
                                        castPosition = position
                                        // 暂停兜底状态下拖动：改记的恢复位置，继续时从这里播
                                        if (castPausedAt != null) castPausedAt = position
                                        else scope.launch { DlnaSoap.seek(castDev, position) }
                                    } else {
                                        player.seekTo(position.toDouble())
                                    }
                                    scrubbing = false
                                    scrubPreviewTime = -1f
                                },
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
                    FloatingPlayerButton(listOf(stringResource(R.string.player_aspect_fit), stringResource(R.string.player_aspect_stretch), stringResource(R.string.player_crop), "100%")[aspectMode], stringResource(R.string.player_aspect_ratio)) {
                        aspectMode = (aspectMode + 1) % 4
                        when (aspectMode) {
                            1 -> { player.setProperty("keepaspect", "no"); player.setProperty("video-aspect-override", "no") }
                            2 -> { player.setProperty("keepaspect", "yes"); player.setProperty("video-aspect-override", String.format(java.util.Locale.US, "%.4f", containerAspect)) }
                            3 -> {
                                val w = player.numericProperty("width")
                                val h = player.numericProperty("height")
                                if (w > 0.0) videoWidth = w.toInt()
                                if (h > 0.0) videoHeight = h.toInt()
                                player.setProperty("video-zoom", "0"); videoZoom = 0f; videoPanX = 0f; videoPanY = 0f
                                player.setProperty("keepaspect", "yes"); player.setProperty("video-aspect-override", "no")
                            }
                            else -> { player.setProperty("keepaspect", "yes"); player.setProperty("video-aspect-override", playerPrefs.getString("video-aspect-override", "no") ?: "no") }
                        }
                        showGestureHint(context.getString(R.string.player_aspect_ratio_value, listOf(context.getString(R.string.player_aspect_fit), context.getString(R.string.player_aspect_stretch), context.getString(R.string.player_crop), "100%")[aspectMode]))
                    }
                    FloatingPlayerButton("▣", stringResource(R.string.player_pip)) {
                        if (android.os.Build.VERSION.SDK_INT >= 26) activity?.let { act ->
                            val builder = android.app.PictureInPictureParams.Builder().setAspectRatio(pipAspectRatio)
                            (act as? MainActivity)?.pipSourceRectHint?.takeIf { !it.isEmpty }?.let { builder.setSourceRectHint(it) }
                            act.enterPictureInPictureMode(builder.build())
                        }
                    }
                }

                Text("‹", color = Color.White, fontSize = 31.sp,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp).clip(CircleShape).background(Color.Black.copy(alpha = .45f)).clickable { onBack() }.padding(horizontal = 16.dp, vertical = 4.dp))
                Text(displayName, color = Color.White, fontSize = 14.sp, maxLines = 1,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 66.dp, end = 190.dp, top = 20.dp))
            }
        }

        // 锁屏时唯一留下的小解锁按钮（PiP 不显示）；点它解锁并恢复控制栏
        if (locked && !pipMode) {
            Box(
                Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 12.dp).size(48.dp)
                    .background(Color.Black.copy(alpha = 0.38f), CircleShape)
                    .clickable { locked = false; controlsVisible = true },
                contentAlignment = Alignment.Center
            ) {
                Text("🔓", color = Color.White, fontSize = 20.sp)
            }
        }
    }

    // 投屏选设备弹窗：放在控制层 Box 之外（与字幕/画面 SideDialog 同级），
    // 否则控制栏 4.5 秒自动隐藏会把弹窗一起带走，点屏幕又冒出来
    if (castDialogVisible && !pipMode) {
        AlertDialog(
            onDismissRequest = { castDialogVisible = false },
            title = { Text(stringResource(R.string.player_cast_title)) },
            text = {
                Column {
                    if (castSearching) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp))
                            Text(stringResource(R.string.player_cast_searching))
                        }
                    } else if (castDevices.isEmpty()) {
                        Text(stringResource(R.string.player_cast_none))
                    }
                    castDevices.forEach { device ->
                        Text(
                            "📺 ${device.name}",
                            modifier = Modifier.fillMaxWidth().clickable {
                                castDialogVisible = false
                                scope.launch {
                                    // 已在投同一集时从当前接收端进度续投；暂停兜底时从记的位置
                                    val startAt = castPausedAt ?: position
                                    if (!startCast(device, uri, startAt)) {
                                        if (castMessage.isEmpty()) {
                                            castMessage = context.getString(R.string.player_cast_failed)
                                        }
                                        castDialogVisible = true
                                    }
                                }
                            }.padding(vertical = 12.dp)
                        )
                    }
                    if (castMessage.isNotEmpty()) {
                        Text(castMessage, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    }
                    if (dlnaCompatRisky(displayName)) {
                        Text(stringResource(R.string.player_cast_compat_hint), fontSize = 12.sp)
                    }
                    Text(stringResource(R.string.player_cast_subtitle_hint), fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { castDialogVisible = false }) {
                    Text(stringResource(R.string.player_close))
                }
            }
        )
    }

    if (infoPanelVisible && !pipMode) {
        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.CenterStart)
                .padding(start = 10.dp, top = 58.dp, bottom = 92.dp)
                .widthIn(max = 320.dp)
                .fillMaxWidth(0.78f)
                .clip(RoundedCornerShape(22.dp))
                .background(AppTheme.colors.panel.copy(alpha = 0.91f))
                .border(1.dp, AppTheme.colors.border, RoundedCornerShape(22.dp))
                .padding(horizontal = 11.dp, vertical = 9.dp)
                .verticalScroll(androidx.compose.foundation.rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.player_video_info_title), color = AppTheme.colors.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("×", color = AppTheme.colors.text, fontSize = 26.sp, modifier = Modifier.clickable { infoPanelVisible = false }.padding(horizontal = 8.dp))
            }
            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .18f))
            Text(displayName, color = AppTheme.colors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
            PlayerInfoRow(stringResource(R.string.player_path), realPath)
            PlayerInfoRow(stringResource(R.string.player_media_type), mediaMime.ifBlank { context.getString(R.string.player_unknown) })
            PlayerInfoRow(stringResource(R.string.player_video_codec), videoCodec.ifBlank { context.getString(R.string.player_reading_unavailable) })
            PlayerInfoRow(stringResource(R.string.player_video_resolution), if (videoWidth > 0 && videoHeight > 0) "${videoWidth} × ${videoHeight}" else stringResource(R.string.player_reading_unavailable))
            PlayerInfoRow(stringResource(R.string.player_aspect_ratio), String.format(java.util.Locale.US, "%.2f:1", videoAspect))
            PlayerInfoRow(stringResource(R.string.player_frame_rate), if (videoFps > 0f) String.format(java.util.Locale.US, "%.3f fps", videoFps) else stringResource(R.string.player_reading_unavailable))
            PlayerInfoRow(stringResource(R.string.player_video_bitrate), if (videoBitrate > 0L) formatBitrate(videoBitrate) else stringResource(R.string.player_reading_unavailable))
            PlayerInfoRow(stringResource(R.string.player_file_size), if (fileSize >= 0L) formatFileSize(fileSize, stringResource(R.string.player_unknown)) else stringResource(R.string.player_unknown))
            PlayerInfoRow(stringResource(R.string.player_total_duration), formatTime(duration))
            PlayerInfoRow(stringResource(R.string.player_current_position), "${formatTime(position)} / ${formatTime(duration)}")
            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .14f))
            Text(stringResource(R.string.player_track_info), color = PlayerAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            val audioTracks = tracks.filter { it.type == "audio" }
            val subtitleTracks = tracks.filter { it.type == "sub" }
            PlayerInfoRow(stringResource(R.string.player_audio_track), if (audioTracks.isEmpty()) stringResource(R.string.player_none_loading) else stringResource(R.string.player_track_count_prefix, audioTracks.size) + (audioTracks.firstOrNull { it.selected }?.let { it.title.ifBlank { it.language.ifBlank { context.getString(R.string.player_audio_track_id, it.id) } } } ?: stringResource(R.string.player_not_selected)))
            PlayerInfoRow(stringResource(R.string.player_subtitle_track), if (subtitleTracks.isEmpty()) stringResource(R.string.player_none_loading) else stringResource(R.string.player_track_count_prefix, subtitleTracks.size) + (subtitleTracks.firstOrNull { it.selected }?.let { it.title.ifBlank { it.language.ifBlank { context.getString(R.string.player_subtitle_id, it.id) } } } ?: stringResource(R.string.player_not_enabled)))
            val decoder = context.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE).getString("hwdec", "auto-safe") ?: "auto-safe"
            val decoderLabel = if (displayName.substringAfterLast('.', "").lowercase() in listOf("mkv", "webm")) stringResource(R.string.player_software_decoding_container) else when (decoder) { "no" -> stringResource(R.string.player_software_decoding); "auto" -> stringResource(R.string.player_auto_hardware_decoding); "auto-safe" -> stringResource(R.string.player_safe_auto_decoding); else -> decoder }
            PlayerInfoRow(stringResource(R.string.player_decoder_preference), decoderLabel)
            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .14f))
            // 调试模式：mpv 最近日志，黑屏/播不了时看这里，可复制发出来定位
            var debugLogs by remember { mutableStateOf("") }
            LaunchedEffect(infoPanelVisible) {
                while (infoPanelVisible) {
                    debugLogs = player.recentLogs()
                    delay(1000)
                }
            }
            val clipboard = LocalClipboardManager.current
            var debugExpanded by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (debugExpanded) stringResource(R.string.player_debug_log_expanded) else stringResource(R.string.player_debug_log_collapsed), color = PlayerAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).clickable { debugExpanded = !debugExpanded }.padding(vertical = 6.dp))
                if (debugExpanded) Text(stringResource(R.string.player_copy), color = PlayerAccent, fontSize = 12.sp,
                    modifier = Modifier.clickable { clipboard.setText(AnnotatedString(debugLogs)) }.padding(6.dp))
            }
            if (debugExpanded) Text(
                debugLogs.ifBlank { context.getString(R.string.player_no_logs) },
                color = AppTheme.colors.text.copy(alpha = 0.85f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 13.sp
            )
        }
        }
    }

    if (subtitleSettingsVisible && !pipMode) {
        SideDialog(
            title = if (subtitleFilePickerMode) stringResource(R.string.player_select_subtitle_file) else stringResource(R.string.player_subtitle_settings),
            onDismiss = { subtitleSettingsVisible = false; subtitleFilePickerMode = false }
        ) {
            if (subtitleFilePickerMode) {
                // 选字幕文件页：已设文件夹里的全部字幕，同名排前面
                Row(Modifier.fillMaxWidth().clickable { subtitleFilePickerMode = false }.padding(vertical = 8.dp)) { Text(stringResource(R.string.player_back_to_subtitle_settings), color = PlayerAccent) }
                val files = subtitleFiles
                if (subtitleFolderUris.isEmpty()) {
                    Text(stringResource(R.string.player_no_subtitle_folder), color = AppTheme.colors.text)
                    Text(stringResource(R.string.player_subtitle_folder_hint), color = PlayerMuted, fontSize = 12.sp, lineHeight = 17.sp)
                } else if (files == null) {
                    Text(stringResource(R.string.player_searching_subtitles), color = PlayerMuted)
                } else if (files.isEmpty()) {
                    Text(stringResource(R.string.player_no_subtitles_found), color = AppTheme.colors.text)
                    Text(stringResource(R.string.player_subtitle_formats_hint), color = PlayerMuted, fontSize = 12.sp, lineHeight = 17.sp)
                } else {
                    files.forEach { file ->
                        Row(Modifier.fillMaxWidth().clickable { loadExternalSubtitle(file.uri, file.name); subtitleFilePickerMode = false }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(file.name, color = AppTheme.colors.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(file.folder, color = PlayerMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .06f))
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { subtitleFolderPicker.launch(null) }.padding(vertical = 8.dp)) { Text(stringResource(R.string.player_add_folder), color = PlayerAccent) }
                Row(Modifier.fillMaxWidth().clickable { subtitleTargetUri = uri; subtitlePicker.launch(arrayOf("application/x-subrip", "text/vtt", "text/plain", "application/octet-stream", "application/x-ass", "application/x-ssa")) }.padding(vertical = 8.dp)) { Text(stringResource(R.string.player_use_system_picker), color = AppTheme.colors.text) }
            } else {
                    Text(stringResource(R.string.player_subtitle_source), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().clickable { subtitleFilePickerMode = true }.padding(vertical = 8.dp)) { Text(stringResource(R.string.player_add_external_subtitle), color = AppTheme.colors.text) }
                    if (externalSubtitleName.isNotBlank()) Text(stringResource(R.string.player_loaded_value, externalSubtitleName), color = PlayerMuted, fontSize = 11.sp)
                    Row(Modifier.fillMaxWidth().clickable { player.setProperty("sid", "auto") }.padding(vertical = 6.dp)) { Text(stringResource(R.string.player_auto_select_subtitle), color = AppTheme.colors.text) }
                    Row(Modifier.fillMaxWidth().clickable { player.setProperty("sid", "no") }.padding(vertical = 6.dp)) { Text(stringResource(R.string.player_disable_subtitles), color = AppTheme.colors.text) }
                    tracks.filter { it.type == "sub" }.forEach { track ->
                        Row(Modifier.fillMaxWidth().clickable { player.setProperty("sid", track.id) }.padding(vertical = 6.dp)) {
                            Text((track.title.ifBlank { track.language.ifBlank { context.getString(R.string.player_subtitle_track_id, track.id) } }) + if (track.selected) " ✓" else "", color = if (track.selected) PlayerAccent else AppTheme.colors.text)
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    Text(stringResource(R.string.player_subtitle_sync), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.player_time_offset_value, "%.1f".format(java.util.Locale.US, subtitleDelay)), color = AppTheme.colors.text)
                    // 步进按钮各占 1/6 宽、字号 13sp、内边距 2dp：一行放得下，不再折行
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf(-1f, -0.5f, -0.1f, 0.1f, 0.5f, 1f).forEach { delta ->
                            TextButton(onClick = { subtitleDelay = (subtitleDelay + delta).coerceIn(-30f, 30f); player.setProperty("sub-delay", subtitleDelay.toString()); playerPrefs.edit().putString("sub-delay", subtitleDelay.toString()).apply() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp)) { Text(if (delta > 0) "+$delta" else "$delta", fontSize = 13.sp, maxLines = 1) }
                        }
                    }
                    TextButton(onClick = { subtitleDelay = 0f; player.setProperty("sub-delay", "0"); playerPrefs.edit().putString("sub-delay", "0").apply() }) { Text(stringResource(R.string.player_reset_sync)) }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    Text(stringResource(R.string.player_subtitle_appearance), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.player_font_size_value, "%.1f".format(java.util.Locale.US, subtitleScale)), color = AppTheme.colors.text)
                    ThinSlider(value = subtitleScale, onValueChange = { subtitleScale = it; player.setProperty("sub-scale", it.toString()) }, valueRange = 0.5f..2.5f, onValueChangeFinished = { playerPrefs.edit().putString("sub-scale", subtitleScale.toString()).apply() })
                    Text(stringResource(R.string.player_vertical_position_value, subtitlePosition.toInt()), color = AppTheme.colors.text)
                    ThinSlider(value = subtitlePosition, onValueChange = { subtitlePosition = it; player.setProperty("sub-pos", it.toInt().toString()) }, valueRange = 0f..100f, onValueChangeFinished = { playerPrefs.edit().putString("sub-pos", subtitlePosition.toInt().toString()).apply() })
                    Text(stringResource(R.string.player_border_width_value, "%.1f".format(java.util.Locale.US, subtitleBorder)), color = AppTheme.colors.text)
                    ThinSlider(value = subtitleBorder, onValueChange = { subtitleBorder = it; player.setProperty("sub-border-size", it.toString()) }, valueRange = 0f..6f, onValueChangeFinished = { playerPrefs.edit().putString("sub-border-size", subtitleBorder.toString()).apply() })
                    AdvChipRow(listOf(stringResource(R.string.player_color_white) to "#FFFFFF", stringResource(R.string.player_color_yellow) to "#FFFF00", stringResource(R.string.player_color_green) to "#00FF00", stringResource(R.string.player_color_blue) to "#00BFFF"), subtitleColor) { subtitleColor = it; player.setProperty("sub-color", it); playerPrefs.edit().putString("sub-color", it).apply() }
                    Row(Modifier.fillMaxWidth().clickable { subtitleBold = !subtitleBold; player.setProperty("sub-bold", if (subtitleBold) "yes" else "no"); playerPrefs.edit().putString("sub-bold", if (subtitleBold) "yes" else "no").apply() }.padding(vertical = 8.dp)) { Text(if (subtitleBold) stringResource(R.string.player_bold_subtitles_on) else stringResource(R.string.player_bold_subtitles_off), color = AppTheme.colors.text) }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    Text(stringResource(R.string.player_subtitle_style_more), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.player_font_name_hint), color = AppTheme.colors.text)
                    OutlinedTextField(value = subFont, onValueChange = { subFont = it; player.setProperty("sub-font", it); playerPrefs.edit().putString("sub-font", it).apply() }, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(stringResource(R.string.player_font_name_example), color = PlayerMuted) }, colors = OutlinedTextFieldDefaults.colors(focusedTextColor = AppTheme.colors.text, unfocusedTextColor = AppTheme.colors.text, focusedBorderColor = PlayerAccent, unfocusedBorderColor = AppTheme.colors.text.copy(alpha = .3f), cursorColor = PlayerAccent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { keyboardController?.hide() }))
                    Text(stringResource(R.string.player_shadow_offset_value, "%.1f".format(java.util.Locale.US, subShadowOffset)), color = AppTheme.colors.text)
                    ThinSlider(value = subShadowOffset, onValueChange = { subShadowOffset = it; player.setProperty("sub-shadow-offset", it.toString()) }, valueRange = 0f..4f, onValueChangeFinished = { playerPrefs.edit().putString("sub-shadow-offset", subShadowOffset.toString()).apply() })
                    Text(stringResource(R.string.player_shadow_color), color = AppTheme.colors.text)
                    AdvChipRow(listOf(stringResource(R.string.player_color_black) to "#000000", stringResource(R.string.player_color_white) to "#FFFFFF", stringResource(R.string.player_color_yellow) to "#FFFF00", stringResource(R.string.player_color_blue) to "#00BFFF"), subShadowColor) { subShadowColor = it; player.setProperty("sub-shadow-color", it); playerPrefs.edit().putString("sub-shadow-color", it).apply() }
                    Text(stringResource(R.string.player_background_color), color = AppTheme.colors.text)
                    AdvChipRow(listOf(stringResource(R.string.player_transparent) to "#00000000", stringResource(R.string.player_translucent_black) to "#80000000", stringResource(R.string.player_color_black) to "#000000", stringResource(R.string.player_color_white) to "#FFFFFF"), subBackColor) { subBackColor = it; player.setProperty("sub-back-color", it); playerPrefs.edit().putString("sub-back-color", it).apply() }
                    Text(stringResource(R.string.player_outline_color), color = AppTheme.colors.text)
                    AdvChipRow(listOf(stringResource(R.string.player_color_black) to "#000000", stringResource(R.string.player_color_white) to "#FFFFFF", stringResource(R.string.player_color_yellow) to "#FFFF00", stringResource(R.string.player_color_blue) to "#00BFFF"), subBorderColor) { subBorderColor = it; player.setProperty("sub-border-color", it); playerPrefs.edit().putString("sub-border-color", it).apply() }
                    Text(stringResource(R.string.player_horizontal_margin_value, subMarginX.toInt()), color = AppTheme.colors.text)
                    ThinSlider(value = subMarginX, onValueChange = { subMarginX = it; player.setProperty("sub-margin-x", it.toInt().toString()) }, valueRange = 0f..100f, onValueChangeFinished = { playerPrefs.edit().putString("sub-margin-x", subMarginX.toInt().toString()).apply() })
                    Text(stringResource(R.string.player_vertical_margin_value, subMarginY.toInt()), color = AppTheme.colors.text)
                    ThinSlider(value = subMarginY, onValueChange = { subMarginY = it; player.setProperty("sub-margin-y", it.toInt().toString()) }, valueRange = 0f..100f, onValueChangeFinished = { playerPrefs.edit().putString("sub-margin-y", subMarginY.toInt().toString()).apply() })
                    Text(stringResource(R.string.player_horizontal_alignment), color = AppTheme.colors.text)
                    AdvChipRow(listOf(stringResource(R.string.player_left) to "left", stringResource(R.string.player_center) to "center", stringResource(R.string.player_right) to "right"), subAlignX) { subAlignX = it; player.setProperty("sub-align-x", it); playerPrefs.edit().putString("sub-align-x", it).apply() }
                    Text(stringResource(R.string.player_vertical_alignment), color = AppTheme.colors.text)
                    AdvChipRow(listOf(stringResource(R.string.player_top) to "top", stringResource(R.string.player_center) to "center", stringResource(R.string.player_bottom) to "bottom"), subAlignY) { subAlignY = it; player.setProperty("sub-align-y", it); playerPrefs.edit().putString("sub-align-y", it).apply() }
                    Text(stringResource(R.string.player_multiline_alignment), color = AppTheme.colors.text)
                    AdvChipRow(listOf(stringResource(R.string.player_auto) to "auto", stringResource(R.string.player_left) to "left", stringResource(R.string.player_center) to "center", stringResource(R.string.player_right) to "right"), subJustify) { subJustify = it; player.setProperty("sub-justify", it); playerPrefs.edit().putString("sub-justify", it).apply() }
                    Text(stringResource(R.string.player_blur_value, "%.1f".format(java.util.Locale.US, subBlur)), color = AppTheme.colors.text)
                    ThinSlider(value = subBlur, onValueChange = { subBlur = it; player.setProperty("sub-blur", it.toString()) }, valueRange = 0f..2f, onValueChangeFinished = { playerPrefs.edit().putString("sub-blur", subBlur.toString()).apply() })
                    Text(stringResource(R.string.player_letter_spacing_value, "%.1f".format(java.util.Locale.US, subSpacing)), color = AppTheme.colors.text)
                    ThinSlider(value = subSpacing, onValueChange = { subSpacing = it; player.setProperty("sub-spacing", it.toString()) }, valueRange = 0f..5f, onValueChangeFinished = { playerPrefs.edit().putString("sub-spacing", subSpacing.toString()).apply() })
                    AdvToggleRow(assStyleOverride, stringResource(R.string.player_override_ass_style)) { assStyleOverride = !assStyleOverride; player.setProperty("ass-style-override", if (assStyleOverride) "yes" else "no"); playerPrefs.edit().putString("ass-style-override", if (assStyleOverride) "yes" else "no").apply() }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    Text(stringResource(R.string.player_secondary_subtitle), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().clickable { secondarySid = "no"; player.setProperty("secondary-sid", "no"); playerPrefs.edit().putString("secondary-sid", "no").apply() }.padding(vertical = 6.dp)) { Text(stringResource(R.string.player_none) + if (secondarySid == "no") " ✓" else "", color = if (secondarySid == "no") PlayerAccent else AppTheme.colors.text) }
                    tracks.filter { it.type == "sub" }.forEach { track ->
                        Row(Modifier.fillMaxWidth().clickable { secondarySid = track.id; player.setProperty("secondary-sid", track.id); playerPrefs.edit().putString("secondary-sid", track.id).apply() }.padding(vertical = 6.dp)) {
                            Text((track.title.ifBlank { track.language.ifBlank { context.getString(R.string.player_subtitle_track_id, track.id) } }) + if (secondarySid == track.id) " ✓" else "", color = if (secondarySid == track.id) PlayerAccent else AppTheme.colors.text)
                        }
                    }
                    TextButton(onClick = {
                        subtitleScale=1f; subtitleDelay=0f; subtitlePosition=100f; subtitleBorder=2f; subtitleBold=false; subtitleColor="#FFFFFF"; subFont=""; subShadowOffset=0f; subShadowColor="#000000"; subBackColor="#00000000"; subBorderColor="#000000"; subMarginX=25f; subMarginY=22f; subAlignX="center"; subAlignY="bottom"; subJustify="auto"; subBlur=0f; subSpacing=0f; assStyleOverride=false; secondarySid="no"
                        player.setProperty("sub-scale","1"); player.setProperty("sub-delay","0"); player.setProperty("sub-pos","100"); player.setProperty("sub-border-size","2"); player.setProperty("sub-color","#FFFFFF"); player.setProperty("sub-border-color","#000000"); player.setProperty("sub-bold","no"); player.setProperty("sub-font",""); player.setProperty("sub-shadow-offset","0"); player.setProperty("sub-shadow-color","#000000"); player.setProperty("sub-back-color","#00000000"); player.setProperty("sub-margin-x","25"); player.setProperty("sub-margin-y","22"); player.setProperty("sub-align-x","center"); player.setProperty("sub-align-y","bottom"); player.setProperty("sub-justify","auto"); player.setProperty("sub-blur","0"); player.setProperty("sub-spacing","0"); player.setProperty("ass-style-override","no"); player.setProperty("secondary-sid","no")
                        playerPrefs.edit().putString("sub-scale","1").putString("sub-delay","0").putString("sub-pos","100").putString("sub-border-size","2").putString("sub-color","#FFFFFF").putString("sub-border-color","#000000").putString("sub-bold","no").putString("sub-font","").putString("sub-shadow-offset","0").putString("sub-shadow-color","#000000").putString("sub-back-color","#00000000").putString("sub-margin-x","25").putString("sub-margin-y","22").putString("sub-align-x","center").putString("sub-align-y","bottom").putString("sub-justify","auto").putString("sub-blur","0").putString("sub-spacing","0").putString("ass-style-override","no").putString("secondary-sid","no").apply()
                    }) { Text(stringResource(R.string.player_reset_subtitle_style)) }
            }
        }
    }

    if (pictureSettingsVisible && !pipMode) {
        SideDialog(
            title = if (advancedVideoMode) stringResource(R.string.player_advanced_picture_settings) else stringResource(R.string.player_picture_settings),
            onDismiss = { pictureSettingsVisible = false; advancedVideoMode = false }
        ) {
                    if (advancedVideoMode) {
                        // 高级画面：HDR / 缩放 / 平滑运动 / 降噪 / 色彩管理 / 裁剪 / 截屏
                        Row(Modifier.fillMaxWidth().clickable { advancedVideoMode = false }.padding(vertical = 8.dp)) { Text(stringResource(R.string.player_back_to_picture_settings), color = PlayerAccent) }
                        Text(stringResource(R.string.player_hdr_tone_mapping), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.player_tone_mapping_algorithm), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_auto) to "auto", "hable" to "hable", "mobius" to "mobius", "reinhard" to "reinhard", "bt.2390" to "bt.2390", "spline" to "spline", "clip" to "clip", "linear" to "linear"), advToneMapping) { advToneMapping = it; player.setProperty("tone-mapping", it); playerPrefs.edit().putString("tone-mapping", it).apply() }
                        Text(stringResource(R.string.player_gamut_mapping), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_auto) to "auto", "perceptual" to "perceptual", "relative" to "relative", "saturation" to "saturation", "clip" to "clip"), advGamutMapping) { advGamutMapping = it; player.setProperty("gamut-mapping", it); playerPrefs.edit().putString("gamut-mapping", it).apply() }
                        Text(stringResource(R.string.player_target_peak), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_auto) to "auto", "200" to "200", "400" to "400", "1000" to "1000", "4000" to "4000"), advTargetPeak) { advTargetPeak = it; player.setProperty("target-peak", it); playerPrefs.edit().putString("target-peak", it).apply() }
                        AdvToggleRow(advHdrComputePeak, stringResource(R.string.player_hdr_compute_peak)) { advHdrComputePeak = !advHdrComputePeak; player.setProperty("hdr-compute-peak", if (advHdrComputePeak) "yes" else "no"); playerPrefs.edit().putString("hdr-compute-peak", if (advHdrComputePeak) "yes" else "no").apply() }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text(stringResource(R.string.player_scaling), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.player_upscale_algorithm), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_bilinear) to "bilinear", "bicubic_fast" to "bicubic_fast", "bicubic" to "bicubic", "lanczos" to "lanczos", "spline36" to "spline36", "spline64" to "spline64", "ewa_lanczossharp" to "ewa_lanczossharp"), advScale) { advScale = it; player.setProperty("scale", it); playerPrefs.edit().putString("scale", it).apply() }
                        Text(stringResource(R.string.player_downscale_algorithm), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_bilinear) to "bilinear", "bicubic_fast" to "bicubic_fast", "bicubic" to "bicubic", "lanczos" to "lanczos", "spline36" to "spline36", "spline64" to "spline64", "ewa_lanczossharp" to "ewa_lanczossharp"), advDscale) { advDscale = it; player.setProperty("dscale", it); playerPrefs.edit().putString("dscale", it).apply() }
                        Text(stringResource(R.string.player_chroma_scaling_algorithm), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_bilinear) to "bilinear", "bicubic_fast" to "bicubic_fast", "bicubic" to "bicubic", "lanczos" to "lanczos", "spline36" to "spline36", "spline64" to "spline64", "ewa_lanczossharp" to "ewa_lanczossharp"), advCscale) { advCscale = it; player.setProperty("cscale", it); playerPrefs.edit().putString("cscale", it).apply() }
                        AdvToggleRow(advSigmoidUp, stringResource(R.string.player_sigmoid_upscaling)) { advSigmoidUp = !advSigmoidUp; player.setProperty("sigmoid-upscaling", if (advSigmoidUp) "yes" else "no"); playerPrefs.edit().putString("sigmoid-upscaling", if (advSigmoidUp) "yes" else "no").apply() }
                        AdvToggleRow(advLinearUp, stringResource(R.string.player_linear_upscaling)) { advLinearUp = !advLinearUp; player.setProperty("linear-upscaling", if (advLinearUp) "yes" else "no"); playerPrefs.edit().putString("linear-upscaling", if (advLinearUp) "yes" else "no").apply() }
                        AdvToggleRow(advLinearDown, stringResource(R.string.player_linear_downscaling)) { advLinearDown = !advLinearDown; player.setProperty("linear-downscaling", if (advLinearDown) "yes" else "no"); playerPrefs.edit().putString("linear-downscaling", if (advLinearDown) "yes" else "no").apply() }
                        AdvToggleRow(advCorrectDown, stringResource(R.string.player_correct_downscaling)) { advCorrectDown = !advCorrectDown; player.setProperty("correct-downscaling", if (advCorrectDown) "yes" else "no"); playerPrefs.edit().putString("correct-downscaling", if (advCorrectDown) "yes" else "no").apply() }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text(stringResource(R.string.player_smooth_motion), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                        AdvToggleRow(advInterpolation, stringResource(R.string.player_interpolation)) { advInterpolation = !advInterpolation; player.setProperty("interpolation", if (advInterpolation) "yes" else "no"); playerPrefs.edit().putString("interpolation", if (advInterpolation) "yes" else "no").apply() }
                        Text(stringResource(R.string.player_video_sync_mode), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_audio_sync) to "audio", "display-resample" to "display-resample", "display-vdrop" to "display-vdrop", "display-adrop" to "display-adrop", "display-desync" to "display-desync"), advVideoSync) { advVideoSync = it; player.setProperty("video-sync", it); playerPrefs.edit().putString("video-sync", it).apply() }
                        Text(stringResource(R.string.player_interpolation_algorithm), color = AppTheme.colors.text)
                        AdvChipRow(listOf("oversample" to "oversample", "linear" to "linear", "catmull" to "catmull", "mitchell" to "mitchell"), advTscale) { advTscale = it; player.setProperty("tscale", it); playerPrefs.edit().putString("tscale", it).apply() }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text(stringResource(R.string.player_denoise), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                        AdvToggleRow(hqdn3dOn, stringResource(R.string.player_denoise_hqdn3d)) { hqdn3dOn = !hqdn3dOn; playerPrefs.edit().putString("hqdn3d", if (hqdn3dOn) "yes" else "no").apply(); applyVideoFilters() }
                        Text(stringResource(R.string.player_spatial_strength_value, hqdn3dSpatial.toInt()), color = AppTheme.colors.text)
                        ThinSlider(value = hqdn3dSpatial, onValueChange = { hqdn3dSpatial = it; applyVideoFilters() }, valueRange = 0f..10f, onValueChangeFinished = { playerPrefs.edit().putString("hqdn3d-spatial", hqdn3dSpatial.toString()).apply() })
                        Text(stringResource(R.string.player_temporal_strength_value, hqdn3dTemporal.toInt()), color = AppTheme.colors.text)
                        ThinSlider(value = hqdn3dTemporal, onValueChange = { hqdn3dTemporal = it; applyVideoFilters() }, valueRange = 0f..10f, onValueChangeFinished = { playerPrefs.edit().putString("hqdn3d-temporal", hqdn3dTemporal.toString()).apply() })
                        AdvToggleRow(gradfunOn, stringResource(R.string.player_deband_gradfun)) { gradfunOn = !gradfunOn; playerPrefs.edit().putString("gradfun", if (gradfunOn) "yes" else "no").apply(); applyVideoFilters() }
                        Text(stringResource(R.string.player_deband_strength_value, "%.1f".format(java.util.Locale.US, gradfunStrength)), color = AppTheme.colors.text)
                        ThinSlider(value = gradfunStrength, onValueChange = { gradfunStrength = it; applyVideoFilters() }, valueRange = 0.5f..4f, onValueChangeFinished = { playerPrefs.edit().putString("gradfun-strength", gradfunStrength.toString()).apply() })
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text(stringResource(R.string.player_color_management), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.player_output_levels), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_auto) to "auto", stringResource(R.string.player_limited) to "limited", stringResource(R.string.player_full) to "full"), advOutputLevels) { advOutputLevels = it; player.setProperty("video-output-levels", it); playerPrefs.edit().putString("video-output-levels", it).apply() }
                        Text(stringResource(R.string.player_dither_depth), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_auto) to "auto", "8" to "8", "16" to "16"), advDitherDepth) { advDitherDepth = it; player.setProperty("dither-depth", it); playerPrefs.edit().putString("dither-depth", it).apply() }
                        Text(stringResource(R.string.player_target_gamut), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_auto) to "auto", "bt.709" to "bt.709", "bt.2020" to "bt.2020", "dci-p3" to "dci-p3"), advTargetPrim) { advTargetPrim = it; player.setProperty("target-prim", it); playerPrefs.edit().putString("target-prim", it).apply() }
                        Text(stringResource(R.string.player_target_transfer), color = AppTheme.colors.text)
                        AdvChipRow(listOf(stringResource(R.string.player_auto) to "auto", "bt.1886" to "bt.1886", "srgb" to "srgb", "gamma2.2" to "gamma2.2", "pq" to "pq", "hlg" to "hlg", "linear" to "linear"), advTargetTrc) { advTargetTrc = it; player.setProperty("target-trc", it); playerPrefs.edit().putString("target-trc", it).apply() }
                        AdvToggleRow(advIccAuto, stringResource(R.string.player_icc_auto)) { advIccAuto = !advIccAuto; player.setProperty("icc-profile-auto", if (advIccAuto) "yes" else "no"); playerPrefs.edit().putString("icc-profile-auto", if (advIccAuto) "yes" else "no").apply() }
                        Row(Modifier.fillMaxWidth().clickable { iccPicker.launch(arrayOf("application/octet-stream", "application/vnd.iccprofile")) }.padding(vertical = 8.dp)) { Text(if (advIccPath.isBlank()) stringResource(R.string.player_select_icc_file) else stringResource(R.string.player_icc_file_value, advIccPath.substringAfterLast('/')), color = AppTheme.colors.text) }
                        if (advIccPath.isNotBlank()) Row(Modifier.fillMaxWidth().clickable { advIccPath = ""; playerPrefs.edit().remove("icc-profile").apply(); player.setProperty("icc-profile", ""); java.io.File(context.cacheDir, "icc_profile.icc").delete() }.padding(vertical = 8.dp)) { Text(stringResource(R.string.player_clear_icc_file), color = AppTheme.colors.text) }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text(stringResource(R.string.player_crop), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.player_crop_values, cropLeft.toInt(), cropRight.toInt(), cropTop.toInt(), cropBottom.toInt()), color = AppTheme.colors.text)
                        Text(stringResource(R.string.player_left), color = AppTheme.colors.text)
                        ThinSlider(value = cropLeft, onValueChange = { cropLeft = it; applyVideoFilters() }, valueRange = 0f..20f, onValueChangeFinished = { playerPrefs.edit().putString("crop-l", cropLeft.toString()).apply() })
                        Text(stringResource(R.string.player_right), color = AppTheme.colors.text)
                        ThinSlider(value = cropRight, onValueChange = { cropRight = it; applyVideoFilters() }, valueRange = 0f..20f, onValueChangeFinished = { playerPrefs.edit().putString("crop-r", cropRight.toString()).apply() })
                        Text(stringResource(R.string.player_top), color = AppTheme.colors.text)
                        ThinSlider(value = cropTop, onValueChange = { cropTop = it; applyVideoFilters() }, valueRange = 0f..20f, onValueChangeFinished = { playerPrefs.edit().putString("crop-t", cropTop.toString()).apply() })
                        Text(stringResource(R.string.player_bottom), color = AppTheme.colors.text)
                        ThinSlider(value = cropBottom, onValueChange = { cropBottom = it; applyVideoFilters() }, valueRange = 0f..20f, onValueChangeFinished = { playerPrefs.edit().putString("crop-b", cropBottom.toString()).apply() })
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text(stringResource(R.string.player_screenshot), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.player_format), color = AppTheme.colors.text)
                        AdvChipRow(listOf("png" to "png", "jpg" to "jpg", "webp" to "webp"), shotFormat) { shotFormat = it; player.setProperty("screenshot-format", it); playerPrefs.edit().putString("screenshot-format", it).apply() }
                        Text(stringResource(R.string.player_jpg_quality_value, shotJpegQuality.toInt()), color = AppTheme.colors.text)
                        ThinSlider(value = shotJpegQuality, onValueChange = { shotJpegQuality = it; player.setProperty("screenshot-jpeg-quality", it.toInt().toString()) }, valueRange = 0f..100f, onValueChangeFinished = { playerPrefs.edit().putString("screenshot-jpeg-quality", shotJpegQuality.toInt().toString()).apply() })
                        Text(stringResource(R.string.player_png_compression_value, shotPngCompression.toInt()), color = AppTheme.colors.text)
                        ThinSlider(value = shotPngCompression, onValueChange = { shotPngCompression = it; player.setProperty("screenshot-png-compression", it.toInt().toString()) }, valueRange = 0f..9f, onValueChangeFinished = { playerPrefs.edit().putString("screenshot-png-compression", shotPngCompression.toInt().toString()).apply() })
                        Text(stringResource(R.string.player_screenshot_template_hint), color = AppTheme.colors.text)
                        OutlinedTextField(value = shotTemplate, onValueChange = { shotTemplate = it; playerPrefs.edit().putString("screenshot-template", it).apply() }, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("%f_%t", color = PlayerMuted) }, colors = OutlinedTextFieldDefaults.colors(focusedTextColor = AppTheme.colors.text, unfocusedTextColor = AppTheme.colors.text, focusedBorderColor = PlayerAccent, unfocusedBorderColor = AppTheme.colors.text.copy(alpha = .3f), cursorColor = PlayerAccent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { keyboardController?.hide() }))
                        TextButton(onClick = {
                            advToneMapping="auto"; advGamutMapping="auto"; advTargetPeak="auto"; advHdrComputePeak=false; advScale="bilinear"; advDscale="bilinear"; advCscale="bilinear"; advSigmoidUp=false; advLinearUp=false; advLinearDown=false; advCorrectDown=false; advInterpolation=false; advVideoSync="audio"; advTscale="oversample"; hqdn3dOn=false; hqdn3dSpatial=4f; hqdn3dTemporal=6f; gradfunOn=false; gradfunStrength=1.2f; advOutputLevels="auto"; advDitherDepth="auto"; advTargetPrim="auto"; advTargetTrc="auto"; advIccAuto=false; advIccPath=""; cropLeft=0f; cropRight=0f; cropTop=0f; cropBottom=0f; shotFormat="png"; shotJpegQuality=90f; shotPngCompression=7f; shotTemplate=""
                            player.setProperty("tone-mapping","auto"); player.setProperty("gamut-mapping","auto"); player.setProperty("target-peak","auto"); player.setProperty("hdr-compute-peak","no"); player.setProperty("scale","bilinear"); player.setProperty("dscale","bilinear"); player.setProperty("cscale","bilinear"); player.setProperty("sigmoid-upscaling","no"); player.setProperty("linear-upscaling","no"); player.setProperty("linear-downscaling","no"); player.setProperty("correct-downscaling","no"); player.setProperty("interpolation","no"); player.setProperty("video-sync","audio"); player.setProperty("tscale","oversample"); player.setProperty("video-output-levels","auto"); player.setProperty("dither-depth","auto"); player.setProperty("target-prim","auto"); player.setProperty("target-trc","auto"); player.setProperty("icc-profile-auto","no"); player.setProperty("icc-profile",""); player.setProperty("screenshot-format","png"); player.setProperty("screenshot-jpeg-quality","90"); player.setProperty("screenshot-png-compression","7")
                            java.io.File(context.cacheDir, "icc_profile.icc").delete()
                            applyVideoFilters()
                            playerPrefs.edit().putString("tone-mapping","auto").putString("gamut-mapping","auto").putString("target-peak","auto").putString("hdr-compute-peak","no").putString("scale","bilinear").putString("dscale","bilinear").putString("cscale","bilinear").putString("sigmoid-upscaling","no").putString("linear-upscaling","no").putString("linear-downscaling","no").putString("correct-downscaling","no").putString("interpolation","no").putString("video-sync","audio").putString("tscale","oversample").putString("hqdn3d","no").putString("hqdn3d-spatial","4").putString("hqdn3d-temporal","6").putString("gradfun","no").putString("gradfun-strength","1.2").putString("video-output-levels","auto").putString("dither-depth","auto").putString("target-prim","auto").putString("target-trc","auto").putString("icc-profile-auto","no").remove("icc-profile").putString("crop-l","0").putString("crop-r","0").putString("crop-t","0").putString("crop-b","0").putString("screenshot-format","png").putString("screenshot-jpeg-quality","90").putString("screenshot-png-compression","7").putString("screenshot-template","").apply()
                        }) { Text(stringResource(R.string.player_reset_advanced_picture)) }
                    } else {
                    Text(stringResource(R.string.player_picture_adjustment), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.player_brightness_value, picBrightness.toInt()), color = AppTheme.colors.text)
                    ThinSlider(value = picBrightness, onValueChange = { picBrightness = it; player.setProperty("brightness", it.toInt().toString()) }, valueRange = -100f..100f, onValueChangeFinished = { playerPrefs.edit().putString("brightness", picBrightness.toInt().toString()).apply() })
                    Text(stringResource(R.string.player_contrast_value, picContrast.toInt()), color = AppTheme.colors.text)
                    ThinSlider(value = picContrast, onValueChange = { picContrast = it; player.setProperty("contrast", it.toInt().toString()) }, valueRange = -100f..100f, onValueChangeFinished = { playerPrefs.edit().putString("contrast", picContrast.toInt().toString()).apply() })
                    Text(stringResource(R.string.player_saturation_value, picSaturation.toInt()), color = AppTheme.colors.text)
                    ThinSlider(value = picSaturation, onValueChange = { picSaturation = it; player.setProperty("saturation", it.toInt().toString()) }, valueRange = -100f..100f, onValueChangeFinished = { playerPrefs.edit().putString("saturation", picSaturation.toInt().toString()).apply() })
                    Text(stringResource(R.string.player_gamma_value, picGamma.toInt()), color = AppTheme.colors.text)
                    ThinSlider(value = picGamma, onValueChange = { picGamma = it; player.setProperty("gamma", it.toInt().toString()) }, valueRange = -100f..100f, onValueChangeFinished = { playerPrefs.edit().putString("gamma", picGamma.toInt().toString()).apply() })
                    Text(stringResource(R.string.player_hue_value, picHue.toInt()), color = AppTheme.colors.text)
                    ThinSlider(value = picHue, onValueChange = { picHue = it; player.setProperty("hue", it.toInt().toString()) }, valueRange = -100f..100f, onValueChangeFinished = { playerPrefs.edit().putString("hue", picHue.toInt().toString()).apply() })
                    Text(stringResource(R.string.player_panscan_value, "%.2f".format(java.util.Locale.US, picPanscan)), color = AppTheme.colors.text)
                    ThinSlider(value = picPanscan, onValueChange = { picPanscan = it; player.setProperty("panscan", it.toString()) }, valueRange = 0f..1f, onValueChangeFinished = { playerPrefs.edit().putString("panscan", picPanscan.toString()).apply() })
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    Text(stringResource(R.string.player_rotate), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(0, 90, 180, 270).forEach { deg ->
                            TextButton(onClick = { videoRotate = deg; player.setProperty("video-rotate", deg.toString()); playerPrefs.edit().putString("video-rotate", deg.toString()).apply() }) { Text("${deg}°", color = if (videoRotate == deg) PlayerAccent else AppTheme.colors.text) }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    Text(stringResource(R.string.player_other), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().clickable { deinterlaceOn = !deinterlaceOn; player.setProperty("deinterlace", if (deinterlaceOn) "yes" else "no"); playerPrefs.edit().putString("deinterlace", if (deinterlaceOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (deinterlaceOn) stringResource(R.string.player_deinterlace_on) else stringResource(R.string.player_deinterlace_off), color = AppTheme.colors.text) }
                    Row(Modifier.fillMaxWidth().clickable { debandOn = !debandOn; player.setProperty("deband", if (debandOn) "yes" else "no"); playerPrefs.edit().putString("deband", if (debandOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (debandOn) stringResource(R.string.player_deband_on) else stringResource(R.string.player_deband_off), color = AppTheme.colors.text) }
                    Text(stringResource(R.string.player_sharpness_value, "%.1f".format(java.util.Locale.US, sharpness)), color = AppTheme.colors.text)
                    ThinSlider(value = sharpness, onValueChange = { sharpness = it; applyVideoFilters() }, valueRange = 0f..1.5f, onValueChangeFinished = { playerPrefs.edit().putString("sharpness", sharpness.toString()).apply() })
                    Row(Modifier.fillMaxWidth().clickable { advancedVideoMode = true }.padding(vertical = 8.dp)) { Text(stringResource(R.string.player_advanced_picture), color = PlayerAccent) }
                    TextButton(onClick = {
                        picBrightness = 0f; picContrast = 0f; picSaturation = 0f; picGamma = 0f; picHue = 0f; picPanscan = 0f; videoRotate = 0; deinterlaceOn = false; debandOn = false; sharpness = 0f
                        player.setProperty("brightness", "0"); player.setProperty("contrast", "0"); player.setProperty("saturation", "0"); player.setProperty("gamma", "0"); player.setProperty("hue", "0"); player.setProperty("panscan", "0"); player.setProperty("video-rotate", "0"); player.setProperty("deinterlace", "no"); player.setProperty("deband", "no")
                        applyVideoFilters()
                        playerPrefs.edit().putString("brightness", "0").putString("contrast", "0").putString("saturation", "0").putString("gamma", "0").putString("hue", "0").putString("panscan", "0").putString("video-rotate", "0").putString("deinterlace", "no").putString("deband", "no").putString("sharpness", "0").apply()
                    }) { Text(stringResource(R.string.player_reset_picture)) }
                    }
        }
    }

    val activeToolTitle = when (activeTool) {
        TOOL_SPEED -> stringResource(R.string.player_speed)
        TOOL_AUDIO -> stringResource(R.string.player_audio)
        TOOL_SUBTITLE -> stringResource(R.string.player_subtitles)
        else -> activeTool ?: ""
    }
    if (!pipMode) activeTool?.let { tool ->
        val available = if (tool == TOOL_SUBTITLE) tracks.filter { it.type == "sub" } else tracks.filter { it.type == "audio" }
        val options = when (tool) {
            TOOL_SPEED -> listOf("0.5×" to "0.5", "0.75×" to "0.75", "1.0×" to "1.0", "1.25×" to "1.25", "1.5×" to "1.5", "2.0×" to "2.0", "3.0×" to "3.0")
            else -> emptyList()
        }
        SideDialog(
            title = activeToolTitle,
            confirmText = context.getString(R.string.player_close),
            onDismiss = { activeTool = null }
        ) {
                    if (tool == TOOL_SUBTITLE || tool == TOOL_AUDIO) {
                        val property = if (tool == TOOL_SUBTITLE) "sid" else "aid"
                        Row(Modifier.fillMaxWidth().clickable {
                            // “自动选择音轨”必须是 aid=auto；aid=no 会静音（之前误写成 no）
                            if (tool == TOOL_AUDIO) player.setProperty("aid", "auto") else player.setProperty(property, "no")
                            activeTool = null
                        }.padding(vertical = 12.dp)) {
                            Text(if (tool == TOOL_SUBTITLE) stringResource(R.string.player_disable_subtitles) else stringResource(R.string.player_auto_select_audio_track), color = AppTheme.colors.text)
                        }
                        if (tool == TOOL_AUDIO) {
                            Text(stringResource(R.string.player_audio_channels), color = PlayerAccent, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                            listOf(stringResource(R.string.player_auto) to "auto", stringResource(R.string.player_stereo) to "stereo", stringResource(R.string.player_original_channels) to "original").forEach { (label, mode) ->
                                Row(Modifier.fillMaxWidth().clickable {
                                    player.setProperty("audio-channels", if (mode == "original") "auto" else mode)
                                    context.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE).edit().putString("audio-channel", mode).apply()
                                }.padding(vertical = 10.dp)) {
                                    Text(label, color = AppTheme.colors.text)
                                }
                            }
                            Text(stringResource(R.string.player_audio_track_selection), color = PlayerAccent, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                        }
                        if (available.isEmpty()) Text(stringResource(R.string.player_no_tracks_available), color = PlayerMuted)
                        available.forEach { track ->
                            val title = (if (track.title.isNotBlank()) track.title else track.language.ifBlank { context.getString(R.string.player_track) }) + " · #" + track.id + if (track.selected) " ✓" else ""
                            Row(Modifier.fillMaxWidth().clickable {
                                player.setProperty(property, track.id); activeTool = null
                            }.padding(vertical = 12.dp)) {
                                Text(title, color = if (track.selected) PlayerAccent else AppTheme.colors.text)
                            }
                        }
                        if (tool == TOOL_AUDIO) {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                            Text(stringResource(R.string.player_volume), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.player_volume_boost_value, volumeBoost.toInt()), color = AppTheme.colors.text)
                            Slider(value = volumeBoost, onValueChange = { volumeBoost = it; player.setProperty("volume", it.toInt().toString()) }, valueRange = 100f..200f, onValueChangeFinished = { playerPrefs.edit().putString("volume-boost", volumeBoost.toInt().toString()).apply() })
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                            Text(stringResource(R.string.player_av_sync), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.player_time_offset_value, "%.1f".format(java.util.Locale.US, audioDelay)), color = AppTheme.colors.text)
                            // 音画同步步进按钮：与字幕同步同款，一行放得下，不再折行
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                listOf(-1f, -0.5f, -0.1f, 0.1f, 0.5f, 1f).forEach { delta ->
                                    TextButton(onClick = { audioDelay = (audioDelay + delta).coerceIn(-30f, 30f); player.setProperty("audio-delay", audioDelay.toString()); playerPrefs.edit().putString("audio-delay", audioDelay.toString()).apply() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp)) { Text(if (delta > 0) "+$delta" else "$delta", fontSize = 13.sp, maxLines = 1) }
                                }
                            }
                            TextButton(onClick = { audioDelay = 0f; player.setProperty("audio-delay", "0"); playerPrefs.edit().putString("audio-delay", "0").apply() }) { Text(stringResource(R.string.player_reset_sync)) }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                            Text(stringResource(R.string.player_audio_effects), color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                            Row(Modifier.fillMaxWidth().clickable { dynaudnormOn = !dynaudnormOn; applyAudioFilters(); playerPrefs.edit().putString("dynaudnorm", if (dynaudnormOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (dynaudnormOn) stringResource(R.string.player_dynaudnorm_on) else stringResource(R.string.player_dynaudnorm_off), color = AppTheme.colors.text) }
                            Row(Modifier.fillMaxWidth().clickable { extrastereoOn = !extrastereoOn; applyAudioFilters(); playerPrefs.edit().putString("extrastereo", if (extrastereoOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (extrastereoOn) stringResource(R.string.player_extrastereo_on) else stringResource(R.string.player_extrastereo_off), color = AppTheme.colors.text) }
                            Row(Modifier.fillMaxWidth().clickable { earwaxOn = !earwaxOn; applyAudioFilters(); playerPrefs.edit().putString("earwax", if (earwaxOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (earwaxOn) stringResource(R.string.player_earwax_on) else stringResource(R.string.player_earwax_off), color = AppTheme.colors.text) }
                            Text(stringResource(R.string.player_bass_value, "%.1f".format(java.util.Locale.US, bassGain)), color = AppTheme.colors.text)
                            Slider(value = bassGain, onValueChange = { bassGain = it; applyAudioFilters() }, valueRange = -12f..12f, onValueChangeFinished = { playerPrefs.edit().putString("bass-gain", bassGain.toString()).apply() })
                            Text(stringResource(R.string.player_treble_value, "%.1f".format(java.util.Locale.US, trebleGain)), color = AppTheme.colors.text)
                            Slider(value = trebleGain, onValueChange = { trebleGain = it; applyAudioFilters() }, valueRange = -12f..12f, onValueChangeFinished = { playerPrefs.edit().putString("treble-gain", trebleGain.toString()).apply() })
                            TextButton(onClick = {
                                volumeBoost = 100f; audioDelay = 0f; dynaudnormOn = false; extrastereoOn = false; earwaxOn = false; bassGain = 0f; trebleGain = 0f
                                player.setProperty("volume", "100"); player.setProperty("audio-delay", "0")
                                applyAudioFilters()
                                playerPrefs.edit().putString("volume-boost", "100").putString("audio-delay", "0").putString("dynaudnorm", "no").putString("extrastereo", "no").putString("earwax", "no").putString("bass-gain", "0").putString("treble-gain", "0").apply()
                            }) { Text(stringResource(R.string.player_reset_audio)) }
                        }
                    } else if (tool == TOOL_SPEED) {
                        val speedValue = (speedLabel.toFloatOrNull() ?: 1f).coerceIn(0.25f, 3f)
                        Text(stringResource(R.string.player_playback_speed_value, String.format(java.util.Locale.US, "%.2f", speedValue)), color = PlayerAccent, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
                        Slider(value = speedValue, onValueChange = { value ->
                            speedLabel = String.format(java.util.Locale.US, "%.2f", value)
                            player.setProperty("speed", speedLabel)
                        }, valueRange = 0.25f..3f, onValueChangeFinished = {
                            playerPrefs.edit().putString("speed", speedLabel).apply()
                        })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("0.25×", color = Muted, fontSize = 11.sp)
                            Text(stringResource(R.string.player_restore), color = PlayerAccent, fontSize = 12.sp, modifier = Modifier.clickable {
                                speedLabel = "1.0"; player.setProperty("speed", "1.0")
                                playerPrefs.edit().putString("speed", "1.0").apply()
                            }.padding(6.dp))
                            Text("3.0×", color = Muted, fontSize = 11.sp)
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        val adjustableLongPressSpeed = (longPressSpeed.toFloatOrNull() ?: 2f).coerceIn(1.5f, 8f)
                        Text(stringResource(R.string.player_long_press_speed), color = PlayerAccent, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
                        Text(stringResource(R.string.player_current_value, String.format(java.util.Locale.US, "%.1f", adjustableLongPressSpeed)), color = AppTheme.colors.text, fontSize = 14.sp)
                        Slider(
                            value = adjustableLongPressSpeed,
                            onValueChange = { value ->
                                longPressSpeed = String.format(java.util.Locale.US, "%.1f", value)
                            },
                            valueRange = 1.5f..8f,
                            steps = 12,
                            onValueChangeFinished = {
                                playerPrefs.edit().putString("long-press-speed", longPressSpeed).apply()
                            }
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("1.5×", color = Muted, fontSize = 11.sp)
                            Text("8.0×", color = Muted, fontSize = 11.sp)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().clickable {
                            player.setPaused(true); playing = false; activeTool = null
                        }.padding(vertical = 12.dp)) { Text(stringResource(R.string.player_pause_playback), color = AppTheme.colors.text) }
                        Row(Modifier.fillMaxWidth().clickable {
                            player.setPaused(false); playing = true; activeTool = null
                        }.padding(vertical = 12.dp)) { Text(stringResource(R.string.player_resume_playback), color = AppTheme.colors.text) }
                    }
        }
    }
}
