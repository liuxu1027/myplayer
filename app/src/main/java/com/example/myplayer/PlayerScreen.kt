package com.example.myplayer

import android.view.SurfaceHolder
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
import androidx.compose.ui.platform.LocalConfiguration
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
    pipAspectRatio: android.util.Rational = android.util.Rational(16, 9)
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val player = remember(uri) { MpvPlayer() }
    val activity = context as? android.app.Activity
    val view = LocalView.current
    val pipMode = (activity as? MainActivity)?.pipMode ?: false
    val displayName = remember(uri) { resolvePlayerDisplayName(context, uri) }
    BackHandler(enabled = true) { onBack() }

    PlayerImmersiveModeEffect(activity = activity, view = view)

    // libmpv 初始化三态：0=初始化中 1=成功 2=失败（初始化中不显示失败文案）
    var initState by remember { mutableStateOf(0) }
    val ready = initState == 1
    var surfaceReady by remember(uri) { mutableStateOf(false) }
    var mediaLoadStarted by remember(uri) { mutableStateOf(false) }
    var fileLoaded by remember(uri) { mutableStateOf(false) }
    var resumeApplied by remember(uri) { mutableStateOf(false) }
    // 按 uri 记住：切集时新 mpv 实例默认自动播放，状态同步重置为播放中，
    // 否则连播切集后通知栏/播放按钮会显示已暂停（上一集播完时被设成 false）。
    var playing by remember(uri) { mutableStateOf(true) }
    var controlsVisible by remember { mutableStateOf(true) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }
    // 加载/缓冲/失败提示（网络播放尤其需要，本地文件一般一闪而过）
    var buffering by remember(uri) { mutableStateOf(false) }
    var bufferingPercent by remember(uri) { mutableIntStateOf(0) }
    var loadFailed by remember(uri) { mutableStateOf(false) }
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
    val playerPrefs = remember { context.getSharedPreferences(PreferenceFiles.PLAYER_SETTINGS, android.content.Context.MODE_PRIVATE) }
    var subtitleScale by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SUB_SCALE, "1.0")?.toFloatOrNull() ?: 1f) }
    var subtitleDelay by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SUB_DELAY, "0")?.toFloatOrNull() ?: 0f) }
    var subtitlePosition by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SUB_POS, "100")?.toFloatOrNull() ?: 100f) }
    var subtitleBorder by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SUB_BORDER_SIZE, "2.0")?.toFloatOrNull() ?: 2f) }
    var subtitleBold by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SUB_BOLD, "no") == "yes") }
    var subtitleColor by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SUB_COLOR, "#FFFFFF") ?: "#FFFFFF") }
    // 画面设置：持久化偏好（player_settings），初始化时统一刷进 mpv；滑块拖动即实时生效
    var pictureSettingsVisible by remember { mutableStateOf(false) }
    var picBrightness by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.BRIGHTNESS, "0")?.toFloatOrNull() ?: 0f) }
    var picContrast by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.CONTRAST, "0")?.toFloatOrNull() ?: 0f) }
    var picSaturation by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SATURATION, "0")?.toFloatOrNull() ?: 0f) }
    var picGamma by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.GAMMA, "0")?.toFloatOrNull() ?: 0f) }
    var picHue by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.HUE, "0")?.toFloatOrNull() ?: 0f) }
    var picPanscan by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.PANSCAN, "0")?.toFloatOrNull() ?: 0f) }
    var videoRotate by remember { mutableIntStateOf(playerPrefs.getString(PreferenceKeys.VIDEO_ROTATE, "0")?.toIntOrNull() ?: 0) }
    var deinterlaceOn by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.DEINTERLACE, "no") == "yes") }
    var debandOn by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.DEBAND, "no") == "yes") }
    var sharpness by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SHARPNESS, "0")?.toFloatOrNull() ?: 0f) }
    // 高级画面：HDR / 缩放 / 平滑运动 / 降噪 / 色彩管理 / 裁剪 / 截屏（player_settings 持久化，初始化时统一刷进 mpv）
    var advancedVideoMode by remember { mutableStateOf(false) }
    var advToneMapping by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.TONE_MAPPING, "auto") ?: "auto") }
    var advGamutMapping by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.GAMUT_MAPPING, "auto") ?: "auto") }
    var advTargetPeak by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.TARGET_PEAK, "auto") ?: "auto") }
    var advHdrComputePeak by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.HDR_COMPUTE_PEAK, "no") == "yes") }
    var advScale by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SCALE, "bilinear") ?: "bilinear") }
    var advDscale by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.DSCALE, "bilinear") ?: "bilinear") }
    var advCscale by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.CSCALE, "bilinear") ?: "bilinear") }
    var advSigmoidUp by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SIGMOID_UPSCALING, "no") == "yes") }
    var advLinearUp by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.LINEAR_UPSCALING, "no") == "yes") }
    var advLinearDown by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.LINEAR_DOWNSCALING, "no") == "yes") }
    var advCorrectDown by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.CORRECT_DOWNSCALING, "no") == "yes") }
    var advInterpolation by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.INTERPOLATION, "no") == "yes") }
    var advVideoSync by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.VIDEO_SYNC, "audio") ?: "audio") }
    var advTscale by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.TSCALE, "oversample") ?: "oversample") }
    var hqdn3dOn by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.HQDN3D, "no") == "yes") }
    var hqdn3dSpatial by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.HQDN3D_SPATIAL, "4")?.toFloatOrNull() ?: 4f) }
    var hqdn3dTemporal by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.HQDN3D_TEMPORAL, "6")?.toFloatOrNull() ?: 6f) }
    var gradfunOn by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.GRADFUN, "no") == "yes") }
    var gradfunStrength by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.GRADFUN_STRENGTH, "1.2")?.toFloatOrNull() ?: 1.2f) }
    var advOutputLevels by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.VIDEO_OUTPUT_LEVELS, "auto") ?: "auto") }
    var advDitherDepth by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.DITHER_DEPTH, "auto") ?: "auto") }
    var advTargetPrim by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.TARGET_PRIM, "auto") ?: "auto") }
    var advTargetTrc by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.TARGET_TRC, "auto") ?: "auto") }
    var advIccAuto by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.ICC_PROFILE_AUTO, "no") == "yes") }
    var advIccPath by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.ICC_PROFILE, "") ?: "") }
    var cropLeft by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.CROP_L, "0")?.toFloatOrNull() ?: 0f) }
    var cropRight by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.CROP_R, "0")?.toFloatOrNull() ?: 0f) }
    var cropTop by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.CROP_T, "0")?.toFloatOrNull() ?: 0f) }
    var cropBottom by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.CROP_B, "0")?.toFloatOrNull() ?: 0f) }
    var shotFormat by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SCREENSHOT_FORMAT, "png") ?: "png") }
    var shotJpegQuality by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SCREENSHOT_JPEG_QUALITY, "90")?.toFloatOrNull() ?: 90f) }
    var shotPngCompression by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SCREENSHOT_PNG_COMPRESSION, "7")?.toFloatOrNull() ?: 7f) }
    var shotTemplate by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SCREENSHOT_TEMPLATE, "") ?: "") }
    // 字幕更多样式：字体 / 阴影 / 背景 / 描边颜色 / 边距 / 对齐 / 模糊 / 间距 / ASS 覆盖 / 第二字幕
    var subFont by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SUB_FONT, "") ?: "") }
    var subShadowOffset by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SUB_SHADOW_OFFSET, "0")?.toFloatOrNull() ?: 0f) }
    var subShadowColor by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SUB_SHADOW_COLOR, "#000000") ?: "#000000") }
    var subBackColor by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SUB_BACK_COLOR, "#00000000") ?: "#00000000") }
    var subBorderColor by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SUB_BORDER_COLOR, "#000000") ?: "#000000") }
    var subMarginX by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SUB_MARGIN_X, "25")?.toFloatOrNull() ?: 25f) }
    var subMarginY by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SUB_MARGIN_Y, "22")?.toFloatOrNull() ?: 22f) }
    var subAlignX by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SUB_ALIGN_X, "center") ?: "center") }
    var subAlignY by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SUB_ALIGN_Y, "bottom") ?: "bottom") }
    var subJustify by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SUB_JUSTIFY, "auto") ?: "auto") }
    var subBlur by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SUB_BLUR, "0")?.toFloatOrNull() ?: 0f) }
    var subSpacing by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.SUB_SPACING, "0")?.toFloatOrNull() ?: 0f) }
    var assStyleOverride by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.ASS_STYLE_OVERRIDE, "no") == "yes") }
    var secondarySid by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SECONDARY_SID, "no") ?: "no") }
    // 声音设置：同上持久化；音效走 af 滤镜链
    var volumeBoost by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.VOLUME_BOOST, "100")?.toFloatOrNull() ?: 100f) }
    var audioDelay by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.AUDIO_DELAY, "0")?.toFloatOrNull() ?: 0f) }
    var dynaudnormOn by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.DYNAUDNORM, "no") == "yes") }
    var extrastereoOn by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.EXTRASTEREO, "no") == "yes") }
    var earwaxOn by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.EARWAX, "no") == "yes") }
    var bassGain by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.BASS_GAIN, "0")?.toFloatOrNull() ?: 0f) }
    var trebleGain by remember { mutableFloatStateOf(playerPrefs.getString(PreferenceKeys.TREBLE_GAIN, "0")?.toFloatOrNull() ?: 0f) }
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
                playerPrefs.edit().putString(PreferenceKeys.ICC_PROFILE, ok).apply()
                player.setProperty("icc-profile", ok)
                gestureHint = "已应用 ICC 文件"
            } else {
                gestureHint = "ICC 文件读取失败"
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
    var speedLabel by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.SPEED, "1.0") ?: "1.0") }
    // 长按倍速：倍速弹窗里可选（1.5–8 倍），默认 2 倍；按住加速、松手恢复 speedLabel
    var longPressSpeed by remember { mutableStateOf(playerPrefs.getString(PreferenceKeys.LONG_PRESS_SPEED, "2.0") ?: "2.0") }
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
        onDispose { runCatching { previewRetrieverHolder[0]?.release() } }
    }
    var aspectMode by remember { mutableIntStateOf(0) }
    var moreExpanded by remember { mutableStateOf(false) }
    var moreSub by remember { mutableStateOf<String?>(null) }
    var gestureHintDurationMs by remember { mutableLongStateOf(850L) }
    var leftHanded by remember { mutableStateOf(false) }
    var backgroundAudio by remember(uri) { mutableStateOf(false) }
    var flipH by remember(uri) { mutableStateOf(false) }
    var flipV by remember(uri) { mutableStateOf(false) }
    // Filter-chain construction is pure Kotlin and covered by unit tests; this layer only applies it to mpv.
    val applyVideoFilters = {
        val chain = buildVideoFilterChain(
            VideoFilterSettings(
                cropLeft = cropLeft,
                cropRight = cropRight,
                cropTop = cropTop,
                cropBottom = cropBottom,
                hqdn3dOn = hqdn3dOn,
                hqdn3dSpatial = hqdn3dSpatial,
                hqdn3dTemporal = hqdn3dTemporal,
                gradfunOn = gradfunOn,
                gradfunStrength = gradfunStrength,
                flipH = flipH,
                flipV = flipV,
                sharpness = sharpness
            ),
            videoWidth = player.numericProperty("video-params/w"),
            videoHeight = player.numericProperty("video-params/h")
        )
        player.setProperty("vf", chain)
    }
    val applyAudioFilters = {
        val chain = buildAudioFilterChain(
            AudioFilterSettings(
                dynaudnormOn = dynaudnormOn,
                extrastereoOn = extrastereoOn,
                earwaxOn = earwaxOn,
                bassGain = bassGain,
                trebleGain = trebleGain
            )
        )
        player.setProperty("af", chain)
    }
    var seekPreview by remember { mutableFloatStateOf(-1f) }
    // 预览抽帧：进度条拖动与横滑快进共用。拖动中每 150ms 抽一帧跟手指走（允许慢一截），不等停顿
    LaunchedEffect(scrubbing, seekPreview >= 0f) {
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
                    if (bitmap != null) {
                        if (previewCache.size >= 24) previewCache.remove(previewCache.keys.first())
                        previewCache[bucket] = bitmap
                        scrubPreviewBitmap = bitmap
                    }
                }
            }
            delay(150)
        }
    }
    LaunchedEffect(gestureHint, seekPreview, gestureHintDurationMs, longPressBoosting) {
        if (gestureHint.isNotBlank() && seekPreview < 0f && !longPressBoosting) {
            delay(gestureHintDurationMs)
            gestureHint = ""
            gestureHintDurationMs = 850L
        }
    }
    // 截屏的文件写入与 MediaStore 发布交由独立逻辑层处理。
    val takeScreenshot = {
        scope.launch {
            gestureHint = "正在保存截屏…"
            val vw = player.numericProperty("video-params/w").toInt().coerceAtLeast(0)
            val vh = player.numericProperty("video-params/h").toInt().coerceAtLeast(0)
            val saved = savePlayerScreenshot(
                context = context,
                player = player,
                format = shotFormat,
                template = shotTemplate,
                videoBaseName = videoBaseName,
                width = vw,
                height = vh
            )
            gestureHintDurationMs = 4000L
            gestureHint = saved
        }
    }
    // 捏合缩放总倍数 = 2^videoZoom（-1..2）；平移是总偏移占容器宽/高的比例。
    // 应用时先长画面框（吃黑边），长满后剩余倍数/偏移才交给 mpv 的 video-zoom/video-pan。
    var videoZoom by remember { mutableFloatStateOf(0f) }
    var videoPanX by remember { mutableFloatStateOf(0f) }
    var videoPanY by remember { mutableFloatStateOf(0f) }
    val audioManager = remember { context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager }
    val latestPlaying by rememberUpdatedState(playing)
    val latestSpeedLabel by rememberUpdatedState(speedLabel)
    val latestLongPressSpeed by rememberUpdatedState(longPressSpeed)
    val latestBackgroundAudio by rememberUpdatedState(backgroundAudio)
    val latestPosition by rememberUpdatedState(position)
    val latestDuration by rememberUpdatedState(duration)
    val latestQueue by rememberUpdatedState(queue)
    val latestOnSelectMedia by rememberUpdatedState(onSelectMedia)
    var eofNotice by remember(uri) { mutableStateOf(false) }
    var eofHandledForUri by remember(uri) { mutableStateOf(false) }
    // END_FILE and eof-reached can report the same ending through separate paths.
    // Share one guard so queue advancement and the end notice happen only once.
    fun handleEofOnce() {
        if (eofHandledForUri) return
        eofHandledForUri = true
        playing = false
        eofNotice = true
        val idx = latestQueue.indexOf(uri)
        if (idx >= 0 && idx < latestQueue.lastIndex) {
            latestOnSelectMedia(latestQueue[idx + 1])
        } else {
            gestureHint = "播放已结束"
        }
    }
    // 保持原有保存时机，只把持久化细节移出播放器界面。
    val saveHistory = {
        savePlaybackHistory(context, uri, displayName, latestPosition, latestDuration)
    }

    LaunchedEffect(playing) {
        if (playing) eofNotice = false else saveHistory()
    }
    // 后台保活：播放器打开期间前台服务一直跑着（锁屏/切后台不被系统杀）；退出播放器时停掉
    LaunchedEffect(playing, uri) {
        PlaybackControl.title = displayName
        PlaybackControl.isPlaying = playing
        startOrUpdatePlaybackService(context)
        onPlayingChanged(playing)
    }
    // Android 13+ 通知权限：只问一次；不授权也能播，只是通知栏看不到控制条
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val prefs = context.getSharedPreferences(PreferenceFiles.PLAYER_SETTINGS, android.content.Context.MODE_PRIVATE)
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED && !prefs.getBoolean(PreferenceKeys.NOTIFICATION_PERMISSION_ASKED, false)) {
                prefs.edit().putBoolean(PreferenceKeys.NOTIFICATION_PERMISSION_ASKED, true).apply()
                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    var brightness by remember {
        mutableFloatStateOf(runCatching { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f).coerceIn(0.02f, 1f))
    }

    PlayerScreenLockEffect(
        context = context,
        player = player,
        isPlaying = latestPlaying,
        backgroundAudio = latestBackgroundAudio,
        onPlayingChanged = { playing = it }
    )

    PlayerPipBrightnessEffect(pipMode = pipMode, activity = activity, brightness = brightness)

    DisposableEffect(player, uri) {
        initState = if (player.initialize(context)) 1 else 2
        if (initState == 1) {
            // 播到结尾：JNI 事件循环回调（MpvPlayer.onEofReached，另一侧改造中）
            player.onEofReached = { handleEofOnce() }
            // 通知栏控制回调（前台服务调回这里；退出播放器时在 onDispose 里清掉）
            PlaybackControl.title = displayName
            PlaybackControl.onTogglePause = {
                // 读 PlaybackControl.isPlaying 而不是 latestPlaying：通知栏点按不走重组，
                // latestPlaying 可能还是旧值，图标会跟实际状态反着；isPlaying 是同步改的普通变量。
                val wasPlaying = PlaybackControl.isPlaying
                PlaybackControl.isPlaying = !wasPlaying
                if (wasPlaying) { player.setPaused(true); playing = false } else { player.setPaused(false); playing = true }
            }
            PlaybackControl.onNext = {
                val idx = latestQueue.indexOf(uri)
                if (idx >= 0 && idx < latestQueue.lastIndex) latestOnSelectMedia(latestQueue[idx + 1])
            }
            PlaybackControl.onPrev = {
                val idx = latestQueue.indexOf(uri)
                if (idx > 0) latestOnSelectMedia(latestQueue[idx - 1])
            }
            // mpv.conf 编辑器（MainActivity 侧）与播放器共用此文件；不存在时跳过
            val confFile = java.io.File(context.filesDir, "mpv.conf")
            if (confFile.exists()) player.loadConfigFile(confFile.absolutePath)
            val prefs = context.getSharedPreferences(PreferenceFiles.PLAYER_SETTINGS, android.content.Context.MODE_PRIVATE)
            // MKV/WebM files can contain codecs or profiles that trigger device-specific
            // MediaCodec failures on some Android devices. Use FFmpeg software decoding
            // for these containers; keep the user's selected decoder for other formats.
            val container = displayName.substringAfterLast('.', "").lowercase()
            val configuredHwdec = prefs.getString(PreferenceKeys.HWDEC, "auto-safe") ?: "auto-safe"
            val effectiveHwdec = if (container == "mkv" || container == "webm") "no" else configuredHwdec
            player.setProperty("hwdec", effectiveHwdec)
            player.setProperty("keepaspect", "yes")
            player.setProperty("brightness", prefs.getString(PreferenceKeys.BRIGHTNESS, "0") ?: "0")
            player.setProperty("contrast", prefs.getString(PreferenceKeys.CONTRAST, "0") ?: "0")
            player.setProperty("saturation", prefs.getString(PreferenceKeys.SATURATION, "0") ?: "0")
            player.setProperty("gamma", prefs.getString(PreferenceKeys.GAMMA, "0") ?: "0")
            player.setProperty("hue", prefs.getString(PreferenceKeys.HUE, "0") ?: "0")
            player.setProperty("panscan", prefs.getString(PreferenceKeys.PANSCAN, "0") ?: "0")
            player.setProperty("video-rotate", prefs.getString(PreferenceKeys.VIDEO_ROTATE, "0") ?: "0")
            player.setProperty("deinterlace", prefs.getString(PreferenceKeys.DEINTERLACE, "no") ?: "no")
            player.setProperty("deband", prefs.getString(PreferenceKeys.DEBAND, "no") ?: "no")
            // 高级画面：HDR / 缩放 / 平滑运动 / 色彩管理 / 截屏（滤镜类的裁剪降噪在 applyVideoFilters 里拼）
            player.setProperty("tone-mapping", prefs.getString(PreferenceKeys.TONE_MAPPING, "auto") ?: "auto")
            player.setProperty("target-peak", prefs.getString(PreferenceKeys.TARGET_PEAK, "auto") ?: "auto")
            player.setProperty("hdr-compute-peak", prefs.getString(PreferenceKeys.HDR_COMPUTE_PEAK, "no") ?: "no")
            player.setProperty("scale", prefs.getString(PreferenceKeys.SCALE, "bilinear") ?: "bilinear")
            player.setProperty("dscale", prefs.getString(PreferenceKeys.DSCALE, "bilinear") ?: "bilinear")
            player.setProperty("cscale", prefs.getString(PreferenceKeys.CSCALE, "bilinear") ?: "bilinear")
            player.setProperty("sigmoid-upscaling", prefs.getString(PreferenceKeys.SIGMOID_UPSCALING, "no") ?: "no")
            player.setProperty("linear-upscaling", prefs.getString(PreferenceKeys.LINEAR_UPSCALING, "no") ?: "no")
            player.setProperty("linear-downscaling", prefs.getString(PreferenceKeys.LINEAR_DOWNSCALING, "no") ?: "no")
            player.setProperty("correct-downscaling", prefs.getString(PreferenceKeys.CORRECT_DOWNSCALING, "no") ?: "no")
            player.setProperty("interpolation", prefs.getString(PreferenceKeys.INTERPOLATION, "no") ?: "no")
            player.setProperty("video-sync", prefs.getString(PreferenceKeys.VIDEO_SYNC, "audio") ?: "audio")
            player.setProperty("tscale", prefs.getString(PreferenceKeys.TSCALE, "oversample") ?: "oversample")
            player.setProperty("video-output-levels", prefs.getString(PreferenceKeys.VIDEO_OUTPUT_LEVELS, "auto") ?: "auto")
            player.setProperty("dither-depth", prefs.getString(PreferenceKeys.DITHER_DEPTH, "auto") ?: "auto")
            player.setProperty("target-prim", prefs.getString(PreferenceKeys.TARGET_PRIM, "auto") ?: "auto")
            player.setProperty("target-trc", prefs.getString(PreferenceKeys.TARGET_TRC, "auto") ?: "auto")
            player.setProperty("icc-profile-auto", prefs.getString(PreferenceKeys.ICC_PROFILE_AUTO, "no") ?: "no")
            val iccPath = prefs.getString(PreferenceKeys.ICC_PROFILE, "") ?: ""
            if (iccPath.isNotBlank() && java.io.File(iccPath).exists()) player.setProperty("icc-profile", iccPath)
            player.setProperty("screenshot-format", prefs.getString(PreferenceKeys.SCREENSHOT_FORMAT, "png") ?: "png")
            player.setProperty("screenshot-jpeg-quality", prefs.getString(PreferenceKeys.SCREENSHOT_JPEG_QUALITY, "90") ?: "90")
            player.setProperty("screenshot-png-compression", prefs.getString(PreferenceKeys.SCREENSHOT_PNG_COMPRESSION, "7") ?: "7")
            // 音量增益走 mpv 音量（手势调的是系统音量，两者是乘积关系）：先把上限提到 200%，再按偏好设音量
            player.setProperty("volume-max", "200")
            player.setProperty("volume", prefs.getString(PreferenceKeys.VOLUME_BOOST, "100") ?: "100")
            player.setProperty("audio-delay", prefs.getString(PreferenceKeys.AUDIO_DELAY, "0") ?: "0")
            player.setProperty("video-zoom", "0")
            player.setProperty("video-pan-x", "0")
            player.setProperty("video-pan-y", "0")
            player.setProperty("sub-scale", prefs.getString(PreferenceKeys.SUB_SCALE, "1.0") ?: "1.0")
            player.setProperty("sub-delay", prefs.getString(PreferenceKeys.SUB_DELAY, "0") ?: "0")
            player.setProperty("sub-pos", prefs.getString(PreferenceKeys.SUB_POS, "100") ?: "100")
            player.setProperty("sub-border-size", prefs.getString(PreferenceKeys.SUB_BORDER_SIZE, "2.0") ?: "2.0")
            player.setProperty("sub-color", prefs.getString(PreferenceKeys.SUB_COLOR, "#FFFFFF") ?: "#FFFFFF")
            player.setProperty("sub-border-color", prefs.getString(PreferenceKeys.SUB_BORDER_COLOR, "#000000") ?: "#000000")
            player.setProperty("sub-bold", prefs.getString(PreferenceKeys.SUB_BOLD, "no") ?: "no")
            // 字幕更多样式
            player.setProperty("sub-font", prefs.getString(PreferenceKeys.SUB_FONT, "") ?: "")
            player.setProperty("sub-shadow-offset", prefs.getString(PreferenceKeys.SUB_SHADOW_OFFSET, "0") ?: "0")
            player.setProperty("sub-shadow-color", prefs.getString(PreferenceKeys.SUB_SHADOW_COLOR, "#000000") ?: "#000000")
            player.setProperty("sub-back-color", prefs.getString(PreferenceKeys.SUB_BACK_COLOR, "#00000000") ?: "#00000000")
            player.setProperty("sub-margin-x", prefs.getString(PreferenceKeys.SUB_MARGIN_X, "25") ?: "25")
            player.setProperty("sub-margin-y", prefs.getString(PreferenceKeys.SUB_MARGIN_Y, "22") ?: "22")
            player.setProperty("sub-align-x", prefs.getString(PreferenceKeys.SUB_ALIGN_X, "center") ?: "center")
            player.setProperty("sub-align-y", prefs.getString(PreferenceKeys.SUB_ALIGN_Y, "bottom") ?: "bottom")
            player.setProperty("sub-justify", prefs.getString(PreferenceKeys.SUB_JUSTIFY, "auto") ?: "auto")
            player.setProperty("sub-blur", prefs.getString(PreferenceKeys.SUB_BLUR, "0") ?: "0")
            player.setProperty("sub-spacing", prefs.getString(PreferenceKeys.SUB_SPACING, "0") ?: "0")
            player.setProperty("secondary-sid", prefs.getString(PreferenceKeys.SECONDARY_SID, "no") ?: "no")
            player.setProperty("speed", prefs.getString(PreferenceKeys.SPEED, "1.0") ?: "1.0")
            player.setProperty("video-aspect-override", prefs.getString(PreferenceKeys.VIDEO_ASPECT_OVERRIDE, "no") ?: "no")
            val audioMode = prefs.getString(PreferenceKeys.AUDIO_CHANNEL, "auto") ?: "auto"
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
        onDispose { player.onEofReached = null; player.onFileLoaded = null; onBackgroundAudioChanged(false); saveHistory(); player.release(); PlaybackControl.clear(); stopPlaybackService(context) }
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

    PlayerOrientationRestoreEffect(activity = activity)

    // 加载超时判定：20 秒还没拿到时长，判定加载失败并显示 mpv 错误
    LaunchedEffect(uri) {
        delay(20_000)
        if (duration <= 0f) loadFailed = true
    }

    LaunchedEffect(ready, surfaceReady, uri) {
        if (ready && surfaceReady && !mediaLoadStarted) {
            mediaLoadStarted = true
            // 先注册回调再发起加载，避免较快加载的本地文件错过 FILE_LOADED。
            player.onFileLoaded = { fileLoaded = true }
            player.play(uri)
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
                // 拖进度条期间不覆盖滑块位置，否则每秒被轮询拽回去
                if (!scrubbing) position = p.toFloat().coerceAtMost(duration)
                // 播放进度每 5 秒落盘一次，不再每秒写 SharedPreferences
                val now = System.currentTimeMillis()
                if (shouldPersistPlaybackProgress(now, lastPersistMs)) {
                    lastPersistMs = now
                    persistPlaybackProgress(
                        context = context,
                        uri = uri,
                        displayName = displayName,
                        position = p.toFloat(),
                        duration = if (d > 0.0) d.toFloat() else duration
                    )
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

    LaunchedEffect(ready, surfaceReady, uri) {
        if (ready && surfaceReady && !resumeApplied) {
            // 断点续播等待 FILE_LOADED，但不阻塞下方的播放状态/缓冲轮询。
            val resumeAtSec = if (resumePositionMs > 0L) {
                resumePositionMs / 1000f
            } else {
                readPlaybackResumePosition(context, uri)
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

    PlayerControlsAutoHideEffects(
        controlsVisible = controlsVisible,
        playing = playing,
        infoPanelVisible = infoPanelVisible,
        moreExpanded = moreExpanded,
        moreSub = moreSub,
        scrubbing = scrubbing,
        onControlsVisibleChanged = { controlsVisible = it },
        onScrubbingChanged = { scrubbing = it },
        onScrubPreviewTimeChanged = { scrubPreviewTime = it },
        onMoreExpandedChanged = { moreExpanded = it },
        onMoreSubChanged = { moreSub = it }
    )

    LaunchedEffect(uri) {
        fileSize = runCatching {
            context.contentResolver.query(android.net.Uri.parse(uri), arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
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
.playerGestureInput(
                uri = uri,
                leftHanded = leftHanded,
                density = density,
                player = player,
                activity = activity,
                audioManager = audioManager,
                isPlaying = latestPlaying,
                speedLabel = latestSpeedLabel,
                longPressSpeed = latestLongPressSpeed,
                longPressBoosting = longPressBoosting,
                brightness = brightness,
                videoZoom = videoZoom,
                videoPanX = videoPanX,
                videoPanY = videoPanY,
                aspectMode = aspectMode,
                videoAspect = videoAspect,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                position = latestPosition,
                duration = latestDuration,
                onToggleControls = { controlsVisible = !controlsVisible },
                onTogglePlayback = { playing = !playing; player.setPaused(!playing) },
                onLongPressBoostChanged = { longPressBoosting = it },
                onBrightnessChanged = { next ->
                    brightness = next
                    activity?.window?.let { window ->
                        val attrs = window.attributes
                        attrs.screenBrightness = next
                        window.attributes = attrs
                    }
                },
                onVideoTransformChanged = { zoom, panX, panY ->
                    videoZoom = zoom
                    videoPanX = panX
                    videoPanY = panY
                },
                onSeekPreviewChanged = { seekPreview = it },
                onGestureHintChanged = { gestureHint = it }
            )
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
        LaunchedEffect(mpvZoom, mpvPanX, mpvPanY) {
            player.setProperty("video-zoom", mpvZoom.toString())
            player.setProperty("video-pan-x", mpvPanX.toString())
            player.setProperty("video-pan-y", mpvPanY.toString())
        }
        PlayerVideoSurface(
            uri = uri,
            player = player,
            modifier = Modifier.requiredSize(effectiveBoxWidth, effectiveBoxHeight).align(Alignment.Center)
                .offset(x = maxWidth * boxOffsetFracX, y = maxHeight * boxOffsetFracY),
            bufferWidthPx = bufferWidthPx,
            bufferHeightPx = bufferHeightPx,
            onSurfaceReadyChanged = { surfaceReady = it }
        )

        PlayerGestureFeedback(
            gestureHint = gestureHint,
            seekPreview = seekPreview,
            scrubPreviewBitmap = scrubPreviewBitmap,
            videoAspect = videoAspect,
            duration = duration,
            scrubbing = scrubbing,
            controlsVisible = controlsVisible,
            scrubPreviewTime = scrubPreviewTime,
            maxWidth = maxWidth,
            accentColor = Accent
        )

        if (controlsVisible && !pipMode) {
            // Floating, glass-style controls inspired by the supplied reference.
            Box(Modifier.fillMaxSize()) {
                PlayerTopToolbar(
                    speedLabel = speedLabel, moreExpanded = moreExpanded, moreSub = moreSub,
                    landscape = landscape, activity = activity, timerActive = timerActive,
                    timerRemainingSec = timerRemainingSec, loopEnabled = loopEnabled,
                    abStart = abStart, abEnd = abEnd, position = position,
                    backgroundAudio = backgroundAudio, leftHanded = leftHanded, flipH = flipH, flipV = flipV,
                    player = player,
                    onMoreExpandedChange = { moreExpanded = it }, onMoreSubChange = { moreSub = it },
                    onLandscapeChange = { landscape = it },
                    onTimerSet = { mins ->
                        timerMinutes = mins; timerActive = true
                        timerEndMs = System.currentTimeMillis() + mins * 60_000L
                        timerRemainingSec = mins * 60; moreSub = null
                    },
                    onTimerCancel = { timerActive = false; timerMinutes = 0; timerEndMs = 0L; timerRemainingSec = 0; moreSub = null },
                    onLoopChange = { loopEnabled = it }, onAbStartChange = { abStart = it }, onAbEndChange = { abEnd = it },
                    onGestureHint = { gestureHint = it }, onTakeScreenshot = { takeScreenshot() },
                    onBackgroundAudioChange = { backgroundAudio = it }, onLeftHandedChange = { leftHanded = it },
                    onFlipHChange = { flipH = it; applyVideoFilters() }, onFlipVChange = { flipV = it; applyVideoFilters() },
                    onShowInfo = { infoPanelVisible = !infoPanelVisible; controlsVisible = true },
                    onShowPicture = { pictureSettingsVisible = true; controlsVisible = true },
                    onShowAudio = { activeTool = "声音" },
                    onShowSubtitles = { subtitleSettingsVisible = true; controlsVisible = true },
                    onShowSpeed = { activeTool = "倍速" }
                )

                PlayerStatusOverlay(
                    initState = initState,
                    eofNotice = eofNotice,
                    loadFailed = loadFailed,
                    duration = duration,
                    ready = ready,
                    buffering = buffering,
                    bufferingPercent = bufferingPercent,
                    lastError = if (loadFailed && duration <= 0f) player.lastError() else ""
                )

                PlayerTransportControls(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    queueIndex = queue.indexOf(uri),
                    queueSize = queue.size,
                    playing = playing,
                    position = position,
                    duration = duration,
                    ready = ready,
                    accentColor = Accent,
                    onPrevious = { val index = queue.indexOf(uri); if (index > 0) onSelectMedia(queue[index - 1]) },
                    onNext = { val index = queue.indexOf(uri); if (index >= 0 && index < queue.lastIndex) onSelectMedia(queue[index + 1]) },
                    onTogglePlayback = { playing = !playing; player.setPaused(!playing) },
                    onPositionChange = { value -> position = value; scrubbing = true; scrubPreviewTime = value },
                    onSeekFinished = {
                        player.seekTo(position.toDouble())
                        scrubbing = false
                        scrubPreviewTime = -1f
                    }
                )

                PlayerAspectPipControls(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 104.dp),
                    aspectLabel = listOf("适应", "拉伸", "裁剪", "100%")[aspectMode],
                    onAspectClick = {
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
                            else -> { player.setProperty("keepaspect", "yes"); player.setProperty("video-aspect-override", playerPrefs.getString(PreferenceKeys.VIDEO_ASPECT_OVERRIDE, "no") ?: "no") }
                        }
                        gestureHint = "画面比例：${listOf("适应", "拉伸", "裁剪", "100%")[aspectMode]}"
                    },
                    onPipClick = {
                        if (android.os.Build.VERSION.SDK_INT >= 26) activity?.let {
                            it.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().setAspectRatio(pipAspectRatio).build())
                        }
                    }
                )

                Text("‹", color = Color.White, fontSize = 31.sp,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp).clickable { onBack() })
                Text(displayName, color = Color.White, fontSize = 14.sp, maxLines = 1,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 54.dp, end = 190.dp, top = 20.dp))
            }
        }
    }

    if (infoPanelVisible && !pipMode) {
        val decoderPreference = context.getSharedPreferences(PreferenceFiles.PLAYER_SETTINGS, android.content.Context.MODE_PRIVATE)
            .getString(PreferenceKeys.HWDEC, "auto-safe") ?: "auto-safe"
        PlayerInfoPanel(
            displayName = displayName,
            mediaMime = mediaMime,
            videoCodec = videoCodec,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            videoAspect = videoAspect,
            videoFps = videoFps,
            videoBitrate = videoBitrate,
            fileSize = fileSize,
            duration = duration,
            position = position,
            tracks = tracks,
            decoderPreference = decoderPreference,
            onDismiss = { infoPanelVisible = false },
            readRecentLogs = { player.recentLogs() }
        )
    }

    if (subtitleSettingsVisible && !pipMode) {
        SideDialog(
            title = if (subtitleFilePickerMode) "选择字幕文件" else "字幕设置",
            isLandscape = isLandscape,
            onDismiss = { subtitleSettingsVisible = false; subtitleFilePickerMode = false }
        ) {
            if (subtitleFilePickerMode) {
                PlayerSubtitleFilePickerContent(
                    folderUris = subtitleFolderUris,
                    files = subtitleFiles,
                    onBack = { subtitleFilePickerMode = false },
                    onSelect = { file -> loadExternalSubtitle(file.uri, file.name); subtitleFilePickerMode = false },
                    onAddFolder = { subtitleFolderPicker.launch(null) },
                    onSystemPicker = {
                        subtitleTargetUri = uri
                        subtitlePicker.launch(arrayOf("application/x-subrip", "text/vtt", "text/plain", "application/octet-stream", "application/x-ass", "application/x-ssa"))
                    }
                )
            } else {
                    PlayerSubtitleTrackSourceContent(
                        tracks = tracks.filter { it.type == "sub" },
                        externalSubtitleName = externalSubtitleName,
                        onAddExternal = { subtitleFilePickerMode = true },
                        onAutoSelect = { player.setProperty("sid", "auto") },
                        onDisable = { player.setProperty("sid", "no") },
                        onSelectTrack = { track -> player.setProperty("sid", track.id) }
                    )
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    Text("时间偏移：${"%.1f".format(java.util.Locale.US, subtitleDelay)} 秒", color = AppTheme.colors.text)
                    PlayerOffsetControls(
                        title = "字幕同步",
                        offset = subtitleDelay,
                        unit = "秒",
                        onOffsetChange = { delta ->
                            subtitleDelay = (subtitleDelay + delta).coerceIn(-30f, 30f)
                            player.setProperty("sub-delay", subtitleDelay.toString())
                            playerPrefs.edit().putString(PreferenceKeys.SUB_DELAY, subtitleDelay.toString()).apply()
                        },
                        onReset = {
                            subtitleDelay = 0f
                            player.setProperty("sub-delay", "0")
                            playerPrefs.edit().putString(PreferenceKeys.SUB_DELAY, "0").apply()
                        }
                    )
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    PlayerSettingsSectionHeader("字幕外观")
                    Text("字体大小：${"%.1f".format(java.util.Locale.US, subtitleScale)}×", color = AppTheme.colors.text)
                    ThinSlider(value = subtitleScale, onValueChange = { subtitleScale = it; player.setProperty("sub-scale", it.toString()) }, valueRange = 0.5f..2.5f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.SUB_SCALE, subtitleScale.toString()).apply() })
                    Text("垂直位置：${subtitlePosition.toInt()}%", color = AppTheme.colors.text)
                    ThinSlider(value = subtitlePosition, onValueChange = { subtitlePosition = it; player.setProperty("sub-pos", it.toInt().toString()) }, valueRange = 0f..100f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.SUB_POS, subtitlePosition.toInt().toString()).apply() })
                    Text("描边粗细：${"%.1f".format(java.util.Locale.US, subtitleBorder)}", color = AppTheme.colors.text)
                    ThinSlider(value = subtitleBorder, onValueChange = { subtitleBorder = it; player.setProperty("sub-border-size", it.toString()) }, valueRange = 0f..6f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.SUB_BORDER_SIZE, subtitleBorder.toString()).apply() })
                    AdvChipRow(listOf("白色" to "#FFFFFF", "黄色" to "#FFFF00", "绿色" to "#00FF00", "蓝色" to "#00BFFF"), subtitleColor) { subtitleColor = it; player.setProperty("sub-color", it); playerPrefs.edit().putString(PreferenceKeys.SUB_COLOR, it).apply() }
                    Row(Modifier.fillMaxWidth().clickable { subtitleBold = !subtitleBold; player.setProperty("sub-bold", if (subtitleBold) "yes" else "no"); playerPrefs.edit().putString(PreferenceKeys.SUB_BOLD, if (subtitleBold) "yes" else "no").apply() }.padding(vertical = 8.dp)) { Text(if (subtitleBold) "✓ 粗体字幕" else "□ 粗体字幕", color = AppTheme.colors.text) }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    PlayerSettingsSectionHeader("字幕样式（更多）")
                    Text("字体名：留空用默认（需系统已装该字体）", color = AppTheme.colors.text)
                    OutlinedTextField(value = subFont, onValueChange = { subFont = it; player.setProperty("sub-font", it); playerPrefs.edit().putString(PreferenceKeys.SUB_FONT, it).apply() }, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("如 Noto Sans CJK SC", color = PlayerMuted) }, colors = OutlinedTextFieldDefaults.colors(focusedTextColor = AppTheme.colors.text, unfocusedTextColor = AppTheme.colors.text, focusedBorderColor = PlayerAccent, unfocusedBorderColor = AppTheme.colors.text.copy(alpha = .3f), cursorColor = PlayerAccent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { keyboardController?.hide() }))
                    Text("阴影偏移：${"%.1f".format(java.util.Locale.US, subShadowOffset)}", color = AppTheme.colors.text)
                    ThinSlider(value = subShadowOffset, onValueChange = { subShadowOffset = it; player.setProperty("sub-shadow-offset", it.toString()) }, valueRange = 0f..4f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.SUB_SHADOW_OFFSET, subShadowOffset.toString()).apply() })
                    Text("阴影颜色", color = AppTheme.colors.text)
                    AdvChipRow(listOf("黑色" to "#000000", "白色" to "#FFFFFF", "黄色" to "#FFFF00", "蓝色" to "#00BFFF"), subShadowColor) { subShadowColor = it; player.setProperty("sub-shadow-color", it); playerPrefs.edit().putString(PreferenceKeys.SUB_SHADOW_COLOR, it).apply() }
                    Text("背景颜色", color = AppTheme.colors.text)
                    AdvChipRow(listOf("透明" to "#00000000", "黑色半透明" to "#80000000", "黑色" to "#000000", "白色" to "#FFFFFF"), subBackColor) { subBackColor = it; player.setProperty("sub-back-color", it); playerPrefs.edit().putString(PreferenceKeys.SUB_BACK_COLOR, it).apply() }
                    Text("描边颜色", color = AppTheme.colors.text)
                    AdvChipRow(listOf("黑色" to "#000000", "白色" to "#FFFFFF", "黄色" to "#FFFF00", "蓝色" to "#00BFFF"), subBorderColor) { subBorderColor = it; player.setProperty("sub-border-color", it); playerPrefs.edit().putString(PreferenceKeys.SUB_BORDER_COLOR, it).apply() }
                    Text("左右边距：${subMarginX.toInt()}", color = AppTheme.colors.text)
                    ThinSlider(value = subMarginX, onValueChange = { subMarginX = it; player.setProperty("sub-margin-x", it.toInt().toString()) }, valueRange = 0f..100f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.SUB_MARGIN_X, subMarginX.toInt().toString()).apply() })
                    Text("上下边距：${subMarginY.toInt()}", color = AppTheme.colors.text)
                    ThinSlider(value = subMarginY, onValueChange = { subMarginY = it; player.setProperty("sub-margin-y", it.toInt().toString()) }, valueRange = 0f..100f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.SUB_MARGIN_Y, subMarginY.toInt().toString()).apply() })
                    Text("水平对齐", color = AppTheme.colors.text)
                    AdvChipRow(listOf("左" to "left", "中" to "center", "右" to "right"), subAlignX) { subAlignX = it; player.setProperty("sub-align-x", it); playerPrefs.edit().putString(PreferenceKeys.SUB_ALIGN_X, it).apply() }
                    Text("垂直对齐", color = AppTheme.colors.text)
                    AdvChipRow(listOf("上" to "top", "中" to "center", "下" to "bottom"), subAlignY) { subAlignY = it; player.setProperty("sub-align-y", it); playerPrefs.edit().putString(PreferenceKeys.SUB_ALIGN_Y, it).apply() }
                    Text("多行对齐", color = AppTheme.colors.text)
                    AdvChipRow(listOf("自动" to "auto", "左" to "left", "中" to "center", "右" to "right"), subJustify) { subJustify = it; player.setProperty("sub-justify", it); playerPrefs.edit().putString(PreferenceKeys.SUB_JUSTIFY, it).apply() }
                    Text("模糊：${"%.1f".format(java.util.Locale.US, subBlur)}", color = AppTheme.colors.text)
                    ThinSlider(value = subBlur, onValueChange = { subBlur = it; player.setProperty("sub-blur", it.toString()) }, valueRange = 0f..2f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.SUB_BLUR, subBlur.toString()).apply() })
                    Text("字间距：${"%.1f".format(java.util.Locale.US, subSpacing)}", color = AppTheme.colors.text)
                    ThinSlider(value = subSpacing, onValueChange = { subSpacing = it; player.setProperty("sub-spacing", it.toString()) }, valueRange = 0f..5f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.SUB_SPACING, subSpacing.toString()).apply() })
                    AdvToggleRow(assStyleOverride, "强制覆盖 ASS 自带样式") { assStyleOverride = !assStyleOverride; player.setProperty("ass-style-override", if (assStyleOverride) "yes" else "no"); playerPrefs.edit().putString(PreferenceKeys.ASS_STYLE_OVERRIDE, if (assStyleOverride) "yes" else "no").apply() }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                    Text("第二字幕", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().clickable { secondarySid = "no"; player.setProperty("secondary-sid", "no"); playerPrefs.edit().putString(PreferenceKeys.SECONDARY_SID, "no").apply() }.padding(vertical = 6.dp)) { Text("无" + if (secondarySid == "no") " ✓" else "", color = if (secondarySid == "no") PlayerAccent else AppTheme.colors.text) }
                    tracks.filter { it.type == "sub" }.forEach { track ->
                        Row(Modifier.fillMaxWidth().clickable { secondarySid = track.id; player.setProperty("secondary-sid", track.id); playerPrefs.edit().putString(PreferenceKeys.SECONDARY_SID, track.id).apply() }.padding(vertical = 6.dp)) {
                            Text((track.title.ifBlank { track.language.ifBlank { "字幕轨道 ${track.id}" } }) + if (secondarySid == track.id) " ✓" else "", color = if (secondarySid == track.id) PlayerAccent else AppTheme.colors.text)
                        }
                    }
                    TextButton(onClick = {
                        subtitleScale=1f; subtitleDelay=0f; subtitlePosition=100f; subtitleBorder=2f; subtitleBold=false; subtitleColor="#FFFFFF"; subFont=""; subShadowOffset=0f; subShadowColor="#000000"; subBackColor="#00000000"; subBorderColor="#000000"; subMarginX=25f; subMarginY=22f; subAlignX="center"; subAlignY="bottom"; subJustify="auto"; subBlur=0f; subSpacing=0f; assStyleOverride=false; secondarySid="no"
                        player.setProperty("sub-scale","1"); player.setProperty("sub-delay","0"); player.setProperty("sub-pos","100"); player.setProperty("sub-border-size","2"); player.setProperty("sub-color","#FFFFFF"); player.setProperty("sub-border-color","#000000"); player.setProperty("sub-bold","no"); player.setProperty("sub-font",""); player.setProperty("sub-shadow-offset","0"); player.setProperty("sub-shadow-color","#000000"); player.setProperty("sub-back-color","#00000000"); player.setProperty("sub-margin-x","25"); player.setProperty("sub-margin-y","22"); player.setProperty("sub-align-x","center"); player.setProperty("sub-align-y","bottom"); player.setProperty("sub-justify","auto"); player.setProperty("sub-blur","0"); player.setProperty("sub-spacing","0"); player.setProperty("ass-style-override","no"); player.setProperty("secondary-sid","no")
                        playerPrefs.edit().putString(PreferenceKeys.SUB_SCALE,"1").putString(PreferenceKeys.SUB_DELAY,"0").putString(PreferenceKeys.SUB_POS,"100").putString(PreferenceKeys.SUB_BORDER_SIZE,"2").putString(PreferenceKeys.SUB_COLOR,"#FFFFFF").putString(PreferenceKeys.SUB_BORDER_COLOR,"#000000").putString(PreferenceKeys.SUB_BOLD,"no").putString(PreferenceKeys.SUB_FONT,"").putString(PreferenceKeys.SUB_SHADOW_OFFSET,"0").putString(PreferenceKeys.SUB_SHADOW_COLOR,"#000000").putString(PreferenceKeys.SUB_BACK_COLOR,"#00000000").putString(PreferenceKeys.SUB_MARGIN_X,"25").putString(PreferenceKeys.SUB_MARGIN_Y,"22").putString(PreferenceKeys.SUB_ALIGN_X,"center").putString(PreferenceKeys.SUB_ALIGN_Y,"bottom").putString(PreferenceKeys.SUB_JUSTIFY,"auto").putString(PreferenceKeys.SUB_BLUR,"0").putString(PreferenceKeys.SUB_SPACING,"0").putString(PreferenceKeys.ASS_STYLE_OVERRIDE,"no").putString(PreferenceKeys.SECONDARY_SID,"no").apply()
                    }) { Text("恢复默认字幕样式") }
            }
        }
    }

    if (pictureSettingsVisible && !pipMode) {
        SideDialog(
            title = if (advancedVideoMode) "高级画面设置" else "画面设置",
            isLandscape = isLandscape,
            onDismiss = { pictureSettingsVisible = false; advancedVideoMode = false }
        ) {
                    if (advancedVideoMode) {
                        // 高级画面：HDR / 缩放 / 平滑运动 / 降噪 / 色彩管理 / 裁剪 / 截屏
                        Row(Modifier.fillMaxWidth().clickable { advancedVideoMode = false }.padding(vertical = 8.dp)) { Text("‹ 返回画面设置", color = PlayerAccent) }
                        PlayerSettingsSectionHeader("HDR 色调映射")
                        Text("色调映射算法", color = AppTheme.colors.text)
                        AdvChipRow(listOf("自动" to "auto", "hable" to "hable", "mobius" to "mobius", "reinhard" to "reinhard", "bt.2390" to "bt.2390", "spline" to "spline", "clip" to "clip", "linear" to "linear"), advToneMapping) { advToneMapping = it; player.setProperty("tone-mapping", it); playerPrefs.edit().putString(PreferenceKeys.TONE_MAPPING, it).apply() }
                        Text("色域映射", color = AppTheme.colors.text)
                        AdvChipRow(listOf("自动" to "auto", "perceptual" to "perceptual", "relative" to "relative", "saturation" to "saturation", "clip" to "clip"), advGamutMapping) { advGamutMapping = it; player.setProperty("gamut-mapping", it); playerPrefs.edit().putString(PreferenceKeys.GAMUT_MAPPING, it).apply() }
                        Text("目标峰值亮度（nit）", color = AppTheme.colors.text)
                        AdvChipRow(listOf("自动" to "auto", "200" to "200", "400" to "400", "1000" to "1000", "4000" to "4000"), advTargetPeak) { advTargetPeak = it; player.setProperty("target-peak", it); playerPrefs.edit().putString(PreferenceKeys.TARGET_PEAK, it).apply() }
                        AdvToggleRow(advHdrComputePeak, "按每帧实际亮度算峰值") { advHdrComputePeak = !advHdrComputePeak; player.setProperty("hdr-compute-peak", if (advHdrComputePeak) "yes" else "no"); playerPrefs.edit().putString(PreferenceKeys.HDR_COMPUTE_PEAK, if (advHdrComputePeak) "yes" else "no").apply() }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        PlayerSettingsSectionHeader("缩放")
                        Text("放大算法", color = AppTheme.colors.text)
                        AdvChipRow(listOf("双线性" to "bilinear", "bicubic_fast" to "bicubic_fast", "bicubic" to "bicubic", "lanczos" to "lanczos", "spline36" to "spline36", "spline64" to "spline64", "ewa_lanczossharp" to "ewa_lanczossharp"), advScale) { advScale = it; player.setProperty("scale", it); playerPrefs.edit().putString(PreferenceKeys.SCALE, it).apply() }
                        Text("缩小算法", color = AppTheme.colors.text)
                        AdvChipRow(listOf("双线性" to "bilinear", "bicubic_fast" to "bicubic_fast", "bicubic" to "bicubic", "lanczos" to "lanczos", "spline36" to "spline36", "spline64" to "spline64", "ewa_lanczossharp" to "ewa_lanczossharp"), advDscale) { advDscale = it; player.setProperty("dscale", it); playerPrefs.edit().putString(PreferenceKeys.DSCALE, it).apply() }
                        Text("色度缩放算法", color = AppTheme.colors.text)
                        AdvChipRow(listOf("双线性" to "bilinear", "bicubic_fast" to "bicubic_fast", "bicubic" to "bicubic", "lanczos" to "lanczos", "spline36" to "spline36", "spline64" to "spline64", "ewa_lanczossharp" to "ewa_lanczossharp"), advCscale) { advCscale = it; player.setProperty("cscale", it); playerPrefs.edit().putString(PreferenceKeys.CSCALE, it).apply() }
                        AdvToggleRow(advSigmoidUp, "线性光放大（减少边缘光晕）") { advSigmoidUp = !advSigmoidUp; player.setProperty("sigmoid-upscaling", if (advSigmoidUp) "yes" else "no"); playerPrefs.edit().putString(PreferenceKeys.SIGMOID_UPSCALING, if (advSigmoidUp) "yes" else "no").apply() }
                        AdvToggleRow(advLinearUp, "线性光放大（linear）") { advLinearUp = !advLinearUp; player.setProperty("linear-upscaling", if (advLinearUp) "yes" else "no"); playerPrefs.edit().putString(PreferenceKeys.LINEAR_UPSCALING, if (advLinearUp) "yes" else "no").apply() }
                        AdvToggleRow(advLinearDown, "线性光缩小（linear）") { advLinearDown = !advLinearDown; player.setProperty("linear-downscaling", if (advLinearDown) "yes" else "no"); playerPrefs.edit().putString(PreferenceKeys.LINEAR_DOWNSCALING, if (advLinearDown) "yes" else "no").apply() }
                        AdvToggleRow(advCorrectDown, "修正缩小（correct）") { advCorrectDown = !advCorrectDown; player.setProperty("correct-downscaling", if (advCorrectDown) "yes" else "no"); playerPrefs.edit().putString(PreferenceKeys.CORRECT_DOWNSCALING, if (advCorrectDown) "yes" else "no").apply() }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text("平滑运动", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                        AdvToggleRow(advInterpolation, "插帧平滑运动（费电发热）") { advInterpolation = !advInterpolation; player.setProperty("interpolation", if (advInterpolation) "yes" else "no"); playerPrefs.edit().putString(PreferenceKeys.INTERPOLATION, if (advInterpolation) "yes" else "no").apply() }
                        Text("画面同步方式", color = AppTheme.colors.text)
                        AdvChipRow(listOf("音频" to "audio", "display-resample" to "display-resample", "display-vdrop" to "display-vdrop", "display-adrop" to "display-adrop", "display-desync" to "display-desync"), advVideoSync) { advVideoSync = it; player.setProperty("video-sync", it); playerPrefs.edit().putString(PreferenceKeys.VIDEO_SYNC, it).apply() }
                        Text("插帧算法", color = AppTheme.colors.text)
                        AdvChipRow(listOf("oversample" to "oversample", "linear" to "linear", "catmull" to "catmull", "mitchell" to "mitchell"), advTscale) { advTscale = it; player.setProperty("tscale", it); playerPrefs.edit().putString(PreferenceKeys.TSCALE, it).apply() }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text("降噪", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                        AdvToggleRow(hqdn3dOn, "降噪（hqdn3d）") { hqdn3dOn = !hqdn3dOn; playerPrefs.edit().putString(PreferenceKeys.HQDN3D, if (hqdn3dOn) "yes" else "no").apply(); applyVideoFilters() }
                        Text("空间强度：${hqdn3dSpatial.toInt()}", color = AppTheme.colors.text)
                        ThinSlider(value = hqdn3dSpatial, onValueChange = { hqdn3dSpatial = it; applyVideoFilters() }, valueRange = 0f..10f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.HQDN3D_SPATIAL, hqdn3dSpatial.toString()).apply() })
                        Text("时间强度：${hqdn3dTemporal.toInt()}", color = AppTheme.colors.text)
                        ThinSlider(value = hqdn3dTemporal, onValueChange = { hqdn3dTemporal = it; applyVideoFilters() }, valueRange = 0f..10f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.HQDN3D_TEMPORAL, hqdn3dTemporal.toString()).apply() })
                        AdvToggleRow(gradfunOn, "去色带滤镜（gradfun）") { gradfunOn = !gradfunOn; playerPrefs.edit().putString(PreferenceKeys.GRADFUN, if (gradfunOn) "yes" else "no").apply(); applyVideoFilters() }
                        Text("去色带强度：${"%.1f".format(java.util.Locale.US, gradfunStrength)}", color = AppTheme.colors.text)
                        ThinSlider(value = gradfunStrength, onValueChange = { gradfunStrength = it; applyVideoFilters() }, valueRange = 0.5f..4f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.GRADFUN_STRENGTH, gradfunStrength.toString()).apply() })
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        Text("色彩管理", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
                        Text("输出电平", color = AppTheme.colors.text)
                        AdvChipRow(listOf("自动" to "auto", "有限" to "limited", "全" to "full"), advOutputLevels) { advOutputLevels = it; player.setProperty("video-output-levels", it); playerPrefs.edit().putString(PreferenceKeys.VIDEO_OUTPUT_LEVELS, it).apply() }
                        Text("抖动位数", color = AppTheme.colors.text)
                        AdvChipRow(listOf("自动" to "auto", "8" to "8", "16" to "16"), advDitherDepth) { advDitherDepth = it; player.setProperty("dither-depth", it); playerPrefs.edit().putString(PreferenceKeys.DITHER_DEPTH, it).apply() }
                        Text("目标色域", color = AppTheme.colors.text)
                        AdvChipRow(listOf("自动" to "auto", "bt.709" to "bt.709", "bt.2020" to "bt.2020", "dci-p3" to "dci-p3"), advTargetPrim) { advTargetPrim = it; player.setProperty("target-prim", it); playerPrefs.edit().putString(PreferenceKeys.TARGET_PRIM, it).apply() }
                        Text("目标传输曲线", color = AppTheme.colors.text)
                        AdvChipRow(listOf("自动" to "auto", "bt.1886" to "bt.1886", "srgb" to "srgb", "gamma2.2" to "gamma2.2", "pq" to "pq", "hlg" to "hlg", "linear" to "linear"), advTargetTrc) { advTargetTrc = it; player.setProperty("target-trc", it); playerPrefs.edit().putString(PreferenceKeys.TARGET_TRC, it).apply() }
                        AdvToggleRow(advIccAuto, "自动用屏幕 ICC 校准") { advIccAuto = !advIccAuto; player.setProperty("icc-profile-auto", if (advIccAuto) "yes" else "no"); playerPrefs.edit().putString(PreferenceKeys.ICC_PROFILE_AUTO, if (advIccAuto) "yes" else "no").apply() }
                        Row(Modifier.fillMaxWidth().clickable { iccPicker.launch(arrayOf("application/octet-stream", "application/vnd.iccprofile")) }.padding(vertical = 8.dp)) { Text(if (advIccPath.isBlank()) "＋ 选择 ICC 文件" else "ICC 文件：${advIccPath.substringAfterLast('/')}（点我换一个）", color = AppTheme.colors.text) }
                        if (advIccPath.isNotBlank()) Row(Modifier.fillMaxWidth().clickable { advIccPath = ""; playerPrefs.edit().remove(PreferenceKeys.ICC_PROFILE).apply(); player.setProperty("icc-profile", ""); java.io.File(context.cacheDir, "icc_profile.icc").delete() }.padding(vertical = 8.dp)) { Text("清除 ICC 文件", color = AppTheme.colors.text) }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                        PlayerCropSettingsContent(
                            left = cropLeft,
                            right = cropRight,
                            top = cropTop,
                            bottom = cropBottom,
                            onLeftChange = { cropLeft = it; applyVideoFilters() },
                            onLeftSave = { playerPrefs.edit().putString(PreferenceKeys.CROP_L, cropLeft.toString()).apply() },
                            onRightChange = { cropRight = it; applyVideoFilters() },
                            onRightSave = { playerPrefs.edit().putString(PreferenceKeys.CROP_R, cropRight.toString()).apply() },
                            onTopChange = { cropTop = it; applyVideoFilters() },
                            onTopSave = { playerPrefs.edit().putString(PreferenceKeys.CROP_T, cropTop.toString()).apply() },
                            onBottomChange = { cropBottom = it; applyVideoFilters() },
                            onBottomSave = { playerPrefs.edit().putString(PreferenceKeys.CROP_B, cropBottom.toString()).apply() }
                        )
PlayerScreenshotSettingsContent(
                            format = shotFormat,
                            onFormatChange = { shotFormat = it; player.setProperty("screenshot-format", it); playerPrefs.edit().putString(PreferenceKeys.SCREENSHOT_FORMAT, it).apply() },
                            jpegQuality = shotJpegQuality,
                            onJpegQualityChange = { shotJpegQuality = it; player.setProperty("screenshot-jpeg-quality", it.toInt().toString()) },
                            onJpegQualitySave = { playerPrefs.edit().putString(PreferenceKeys.SCREENSHOT_JPEG_QUALITY, shotJpegQuality.toInt().toString()).apply() },
                            pngCompression = shotPngCompression,
                            onPngCompressionChange = { shotPngCompression = it; player.setProperty("screenshot-png-compression", it.toInt().toString()) },
                            onPngCompressionSave = { playerPrefs.edit().putString(PreferenceKeys.SCREENSHOT_PNG_COMPRESSION, shotPngCompression.toInt().toString()).apply() },
                            template = shotTemplate,
                            onTemplateChange = { shotTemplate = it; playerPrefs.edit().putString(PreferenceKeys.SCREENSHOT_TEMPLATE, it).apply() },
                            keyboardController = keyboardController
                        )
TextButton(onClick = {
                            advToneMapping="auto"; advGamutMapping="auto"; advTargetPeak="auto"; advHdrComputePeak=false; advScale="bilinear"; advDscale="bilinear"; advCscale="bilinear"; advSigmoidUp=false; advLinearUp=false; advLinearDown=false; advCorrectDown=false; advInterpolation=false; advVideoSync="audio"; advTscale="oversample"; hqdn3dOn=false; hqdn3dSpatial=4f; hqdn3dTemporal=6f; gradfunOn=false; gradfunStrength=1.2f; advOutputLevels="auto"; advDitherDepth="auto"; advTargetPrim="auto"; advTargetTrc="auto"; advIccAuto=false; advIccPath=""; cropLeft=0f; cropRight=0f; cropTop=0f; cropBottom=0f; shotFormat="png"; shotJpegQuality=90f; shotPngCompression=7f; shotTemplate=""
                            player.setProperty("tone-mapping","auto"); player.setProperty("gamut-mapping","auto"); player.setProperty("target-peak","auto"); player.setProperty("hdr-compute-peak","no"); player.setProperty("scale","bilinear"); player.setProperty("dscale","bilinear"); player.setProperty("cscale","bilinear"); player.setProperty("sigmoid-upscaling","no"); player.setProperty("linear-upscaling","no"); player.setProperty("linear-downscaling","no"); player.setProperty("correct-downscaling","no"); player.setProperty("interpolation","no"); player.setProperty("video-sync","audio"); player.setProperty("tscale","oversample"); player.setProperty("video-output-levels","auto"); player.setProperty("dither-depth","auto"); player.setProperty("target-prim","auto"); player.setProperty("target-trc","auto"); player.setProperty("icc-profile-auto","no"); player.setProperty("icc-profile",""); player.setProperty("screenshot-format","png"); player.setProperty("screenshot-jpeg-quality","90"); player.setProperty("screenshot-png-compression","7")
                            java.io.File(context.cacheDir, "icc_profile.icc").delete()
                            applyVideoFilters()
                            playerPrefs.edit().putString(PreferenceKeys.TONE_MAPPING,"auto").putString(PreferenceKeys.GAMUT_MAPPING,"auto").putString(PreferenceKeys.TARGET_PEAK,"auto").putString(PreferenceKeys.HDR_COMPUTE_PEAK,"no").putString(PreferenceKeys.SCALE,"bilinear").putString(PreferenceKeys.DSCALE,"bilinear").putString(PreferenceKeys.CSCALE,"bilinear").putString(PreferenceKeys.SIGMOID_UPSCALING,"no").putString(PreferenceKeys.LINEAR_UPSCALING,"no").putString(PreferenceKeys.LINEAR_DOWNSCALING,"no").putString(PreferenceKeys.CORRECT_DOWNSCALING,"no").putString(PreferenceKeys.INTERPOLATION,"no").putString(PreferenceKeys.VIDEO_SYNC,"audio").putString(PreferenceKeys.TSCALE,"oversample").putString(PreferenceKeys.HQDN3D,"no").putString(PreferenceKeys.HQDN3D_SPATIAL,"4").putString(PreferenceKeys.HQDN3D_TEMPORAL,"6").putString(PreferenceKeys.GRADFUN,"no").putString(PreferenceKeys.GRADFUN_STRENGTH,"1.2").putString(PreferenceKeys.VIDEO_OUTPUT_LEVELS,"auto").putString(PreferenceKeys.DITHER_DEPTH,"auto").putString(PreferenceKeys.TARGET_PRIM,"auto").putString(PreferenceKeys.TARGET_TRC,"auto").putString(PreferenceKeys.ICC_PROFILE_AUTO,"no").remove(PreferenceKeys.ICC_PROFILE).putString(PreferenceKeys.CROP_L,"0").putString(PreferenceKeys.CROP_R,"0").putString(PreferenceKeys.CROP_T,"0").putString(PreferenceKeys.CROP_B,"0").putString(PreferenceKeys.SCREENSHOT_FORMAT,"png").putString(PreferenceKeys.SCREENSHOT_JPEG_QUALITY,"90").putString(PreferenceKeys.SCREENSHOT_PNG_COMPRESSION,"7").putString(PreferenceKeys.SCREENSHOT_TEMPLATE,"").apply()
                        }) { Text("恢复默认高级画面") }
                    } else {
                    PlayerPictureBasicControls(
                        brightness = picBrightness,
                        contrast = picContrast,
                        saturation = picSaturation,
                        gamma = picGamma,
                        hue = picHue,
                        panscan = picPanscan,
                        onBrightnessChange = { picBrightness = it; player.setProperty("brightness", it.toInt().toString()) },
                        onBrightnessSave = { playerPrefs.edit().putString(PreferenceKeys.BRIGHTNESS, picBrightness.toInt().toString()).apply() },
                        onContrastChange = { picContrast = it; player.setProperty("contrast", it.toInt().toString()) },
                        onContrastSave = { playerPrefs.edit().putString(PreferenceKeys.CONTRAST, picContrast.toInt().toString()).apply() },
                        onSaturationChange = { picSaturation = it; player.setProperty("saturation", it.toInt().toString()) },
                        onSaturationSave = { playerPrefs.edit().putString(PreferenceKeys.SATURATION, picSaturation.toInt().toString()).apply() },
                        onGammaChange = { picGamma = it; player.setProperty("gamma", it.toInt().toString()) },
                        onGammaSave = { playerPrefs.edit().putString(PreferenceKeys.GAMMA, picGamma.toInt().toString()).apply() },
                        onHueChange = { picHue = it; player.setProperty("hue", it.toInt().toString()) },
                        onHueSave = { playerPrefs.edit().putString(PreferenceKeys.HUE, picHue.toInt().toString()).apply() },
                        onPanscanChange = { picPanscan = it; player.setProperty("panscan", it.toString()) },
                        onPanscanSave = { playerPrefs.edit().putString(PreferenceKeys.PANSCAN, picPanscan.toString()).apply() },
                        videoRotate = videoRotate,
                        onVideoRotateChange = { deg ->
                            videoRotate = deg
                            player.setProperty("video-rotate", deg.toString())
                            playerPrefs.edit().putString(PreferenceKeys.VIDEO_ROTATE, deg.toString()).apply()
                        },
                        deinterlaceOn = deinterlaceOn,
                        onDeinterlaceToggle = {
                            deinterlaceOn = !deinterlaceOn
                            player.setProperty("deinterlace", if (deinterlaceOn) "yes" else "no")
                            playerPrefs.edit().putString(PreferenceKeys.DEINTERLACE, if (deinterlaceOn) "yes" else "no").apply()
                        },
                        debandOn = debandOn,
                        onDebandToggle = {
                            debandOn = !debandOn
                            player.setProperty("deband", if (debandOn) "yes" else "no")
                            playerPrefs.edit().putString(PreferenceKeys.DEBAND, if (debandOn) "yes" else "no").apply()
                        },
                        sharpness = sharpness,
                        onSharpnessChange = { sharpness = it; applyVideoFilters() },
                        onSharpnessSave = { playerPrefs.edit().putString(PreferenceKeys.SHARPNESS, sharpness.toString()).apply() }
                    )
                    Row(Modifier.fillMaxWidth().clickable { advancedVideoMode = true }.padding(vertical = 8.dp)) { Text("高级画面 ›", color = PlayerAccent) }
                    TextButton(onClick = {
                        picBrightness = 0f; picContrast = 0f; picSaturation = 0f; picGamma = 0f; picHue = 0f; picPanscan = 0f; videoRotate = 0; deinterlaceOn = false; debandOn = false; sharpness = 0f
                        player.setProperty("brightness", "0"); player.setProperty("contrast", "0"); player.setProperty("saturation", "0"); player.setProperty("gamma", "0"); player.setProperty("hue", "0"); player.setProperty("panscan", "0"); player.setProperty("video-rotate", "0"); player.setProperty("deinterlace", "no"); player.setProperty("deband", "no")
                        applyVideoFilters()
                        playerPrefs.edit().putString(PreferenceKeys.BRIGHTNESS, "0").putString(PreferenceKeys.CONTRAST, "0").putString(PreferenceKeys.SATURATION, "0").putString(PreferenceKeys.GAMMA, "0").putString(PreferenceKeys.HUE, "0").putString(PreferenceKeys.PANSCAN, "0").putString(PreferenceKeys.VIDEO_ROTATE, "0").putString(PreferenceKeys.DEINTERLACE, "no").putString(PreferenceKeys.DEBAND, "no").putString(PreferenceKeys.SHARPNESS, "0").apply()
                    }) { Text("恢复默认画面") }
                    }
        }
    }

    if (!pipMode) activeTool?.let { tool ->
        val available = if (tool == "字幕") tracks.filter { it.type == "sub" } else tracks.filter { it.type == "audio" }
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
                            Text(if (tool == "字幕") "关闭字幕" else "自动选择音轨", color = AppTheme.colors.text)
                        }
                        if (tool == "声音") {
                            Text("音频声道", color = PlayerAccent, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                            listOf("自动" to "auto", "立体声" to "stereo", "原始声道" to "original").forEach { (label, mode) ->
                                Row(Modifier.fillMaxWidth().clickable {
                                    player.setProperty("audio-channels", if (mode == "original") "auto" else mode)
                                    context.getSharedPreferences(PreferenceFiles.PLAYER_SETTINGS, android.content.Context.MODE_PRIVATE).edit().putString(PreferenceKeys.AUDIO_CHANNEL, mode).apply()
                                }.padding(vertical = 10.dp)) {
                                    Text(label, color = AppTheme.colors.text)
                                }
                            }
                            Text("音轨选择", color = PlayerAccent, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                        }
                        PlayerTrackRows(
                            tracks = available,
                            emptyText = "当前媒体没有可用轨道",
                            onSelect = { track -> player.setProperty(property, track.id); activeTool = null },
                            label = { track ->
                                (if (track.title.isNotBlank()) track.title else track.language.ifBlank { "轨道" }) +
                                    " · #" + track.id + if (track.selected) " ✓" else ""
                            }
                        )
                        if (tool == "声音") {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                            PlayerSettingsSectionHeader("音量")
                            Text("音量增益：${volumeBoost.toInt()}%（手势调的是系统音量，两者相乘）", color = AppTheme.colors.text)
                            Slider(value = volumeBoost, onValueChange = { volumeBoost = it; player.setProperty("volume", it.toInt().toString()) }, valueRange = 100f..200f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.VOLUME_BOOST, volumeBoost.toInt().toString()).apply() })
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                            PlayerOffsetControls(
                                title = "音画同步",
                                offset = audioDelay,
                                unit = "秒",
                                onOffsetChange = { delta ->
                                    audioDelay = (audioDelay + delta).coerceIn(-30f, 30f)
                                    player.setProperty("audio-delay", audioDelay.toString())
                                    playerPrefs.edit().putString(PreferenceKeys.AUDIO_DELAY, audioDelay.toString()).apply()
                                },
                                onReset = {
                                    audioDelay = 0f
                                    player.setProperty("audio-delay", "0")
                                    playerPrefs.edit().putString(PreferenceKeys.AUDIO_DELAY, "0").apply()
                                }
                            )
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
                            PlayerSettingsSectionHeader("音效")
                            Row(Modifier.fillMaxWidth().clickable { dynaudnormOn = !dynaudnormOn; applyAudioFilters(); playerPrefs.edit().putString(PreferenceKeys.DYNAUDNORM, if (dynaudnormOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (dynaudnormOn) "✓ 动态均衡" else "□ 动态均衡", color = AppTheme.colors.text) }
                            Row(Modifier.fillMaxWidth().clickable { extrastereoOn = !extrastereoOn; applyAudioFilters(); playerPrefs.edit().putString(PreferenceKeys.EXTRASTEREO, if (extrastereoOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (extrastereoOn) "✓ 立体声扩展" else "□ 立体声扩展", color = AppTheme.colors.text) }
                            Row(Modifier.fillMaxWidth().clickable { earwaxOn = !earwaxOn; applyAudioFilters(); playerPrefs.edit().putString(PreferenceKeys.EARWAX, if (earwaxOn) "yes" else "no").apply() }.padding(vertical = 10.dp)) { Text(if (earwaxOn) "✓ 耳机串音" else "□ 耳机串音", color = AppTheme.colors.text) }
                            Text("低音：${"%.1f".format(java.util.Locale.US, bassGain)} dB", color = AppTheme.colors.text)
                            Slider(value = bassGain, onValueChange = { bassGain = it; applyAudioFilters() }, valueRange = -12f..12f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.BASS_GAIN, bassGain.toString()).apply() })
                            Text("高音：${"%.1f".format(java.util.Locale.US, trebleGain)} dB", color = AppTheme.colors.text)
                            Slider(value = trebleGain, onValueChange = { trebleGain = it; applyAudioFilters() }, valueRange = -12f..12f, onValueChangeFinished = { playerPrefs.edit().putString(PreferenceKeys.TREBLE_GAIN, trebleGain.toString()).apply() })
                            TextButton(onClick = {
                                volumeBoost = 100f; audioDelay = 0f; dynaudnormOn = false; extrastereoOn = false; earwaxOn = false; bassGain = 0f; trebleGain = 0f
                                player.setProperty("volume", "100"); player.setProperty("audio-delay", "0")
                                applyAudioFilters()
                                playerPrefs.edit().putString(PreferenceKeys.VOLUME_BOOST, "100").putString(PreferenceKeys.AUDIO_DELAY, "0").putString(PreferenceKeys.DYNAUDNORM, "no").putString(PreferenceKeys.EXTRASTEREO, "no").putString(PreferenceKeys.EARWAX, "no").putString(PreferenceKeys.BASS_GAIN, "0").putString(PreferenceKeys.TREBLE_GAIN, "0").apply()
                            }) { Text("恢复默认声音") }
                        }
                    } else if (tool == "倍速") {
                        PlaybackSpeedToolContent(
                            speedLabel = speedLabel,
                            onPlaybackSpeedChange = { value -> speedLabel = value; player.setProperty("speed", value) },
                            onPlaybackSpeedSave = { playerPrefs.edit().putString(PreferenceKeys.SPEED, speedLabel).apply() },
                            longPressSpeed = longPressSpeed,
                            onLongPressSpeedChange = { longPressSpeed = it },
                            onLongPressSpeedSave = { playerPrefs.edit().putString(PreferenceKeys.LONG_PRESS_SPEED, longPressSpeed).apply() }
                        )
                    } else {
                        Row(Modifier.fillMaxWidth().clickable {
                            player.setPaused(true); playing = false; activeTool = null
                        }.padding(vertical = 12.dp)) { Text("暂停播放", color = AppTheme.colors.text) }
                        Row(Modifier.fillMaxWidth().clickable {
                            player.setPaused(false); playing = true; activeTool = null
                        }.padding(vertical = 12.dp)) { Text("继续播放", color = AppTheme.colors.text) }
                    }
        }
    }
}
