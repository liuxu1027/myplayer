package com.example.myplayer

import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF0B1016)
private val Panel = Color(0xFF151D26)
private val PanelSoft = Color(0xFF1C2732)
private val Accent = Color(0xFF83DCCB)
private val Muted = Color(0xFF9AA8B5)
data class LibraryMedia(val uri: String, val name: String, val folder: String, val mime: String, val duration: Long)

class MainActivity : ComponentActivity() {
    var playerActive by mutableStateOf(false)
    var pipMode by mutableStateOf(false)
    private var pipAspectRatio = android.util.Rational(16, 9)

    fun updatePipAspect(aspect: Double) {
        if (!aspect.isFinite() || aspect !in 0.42..2.39) return
        val width = 1000
        val height = (width / aspect).toInt().coerceIn(420, 2380)
        pipAspectRatio = android.util.Rational(width, height)
        if (pipMode && android.os.Build.VERSION.SDK_INT >= 26) {
            runCatching { setPictureInPictureParams(android.app.PictureInPictureParams.Builder().setAspectRatio(pipAspectRatio).build()) }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (playerActive && android.os.Build.VERSION.SDK_INT >= 26) {
            val params = android.app.PictureInPictureParams.Builder()
                .setAspectRatio(pipAspectRatio)
                .build()
            enterPictureInPictureMode(params)
        }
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
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent?.dataString
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    background = Bg,
                    surface = Panel,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                MyPlayerApp(initialUri = incoming)
            }
        }
    }
}

@Composable
private fun MyPlayerApp(initialUri: String?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableStateOf("首页") }
    var currentUri by remember { mutableStateOf(initialUri) }
    var requestedMediaFilter by remember { mutableStateOf("全部") }
    SideEffect { (context as? MainActivity)?.playerActive = currentUri != null }
    var library by remember { mutableStateOf<List<LibraryMedia>>(emptyList()) }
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
            val result = withContext(Dispatchers.IO) { scanMediaLibrary(context) }
            library = result
            scanMessage = "已扫描 ${result.size} 个媒体文件"
            scanning = false
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) refreshLibrary()
        else scanMessage = "未获得媒体读取权限"
    }
    LaunchedEffect(Unit) {
        if (mediaPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) {
            refreshLibrary()
        } else permissionLauncher.launch(mediaPermissions)
    }
    var showUrlDialog by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var selectedSetting by remember { mutableStateOf<String?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { currentUri = it.toString() }
    }
    val openVideoPicker = { filePicker.launch(arrayOf("video/*", "audio/*")) }

    if (currentUri != null) {
        PlayerScreen(uri = currentUri!!, onBack = { currentUri = null }, queue = library.filter { it.mime.startsWith("video/") }.map { it.uri }, onSelectMedia = { currentUri = it })
    } else {
        Scaffold(
            containerColor = Bg,
            bottomBar = {
                NavigationBar(
                    containerColor = Color(0xFF101820),
                    contentColor = Color.White
                ) {
                    listOf("首页", "文件", "网络", "设置").forEach { tab ->
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = {
                                selectedTab = tab
                                if (tab == "网络") showUrlDialog = true
                            },
                            icon = {
                                Text(
                                    when (tab) { "首页" -> "⌂"; "文件" -> "▤"; "网络" -> "↗"; else -> "⚙" },
                                    fontSize = 20.sp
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
            when (selectedTab) {
                "首页" -> HomeScreen(
                    modifier = Modifier.padding(padding),
                    onOpenUrl = { showUrlDialog = true },
                    onOpenLocal = { selectedTab = "文件"; openVideoPicker() },
                    onPlayDemo = { currentUri = it },
                    onOpenCategory = { requestedMediaFilter = it; selectedTab = "空间" },
                    onPlayHistory = { currentUri = it }
                )
                "空间" -> FileSection(
                    modifier = Modifier.padding(padding), media = library, status = scanMessage,
                    onScan = { if (mediaPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) refreshLibrary() else permissionLauncher.launch(mediaPermissions) },
                    onPick = openVideoPicker, onPlay = { currentUri = it }, initialFilter = requestedMediaFilter
                )
                "文件" -> FileSection(
                    modifier = Modifier.padding(padding), media = library, status = scanMessage,
                    onScan = { if (mediaPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) refreshLibrary() else permissionLauncher.launch(mediaPermissions) },
                    onPick = openVideoPicker, onPlay = { currentUri = it }, initialFilter = requestedMediaFilter
                )
                "设置" -> SettingsSection(
                    modifier = Modifier.padding(padding),
                    onSelect = { selectedSetting = it }
                )
                else -> HomeScreen(
                    modifier = Modifier.padding(padding),
                    onOpenUrl = { showUrlDialog = true },
                    onOpenLocal = { selectedTab = "文件"; openVideoPicker() },
                    onPlayDemo = { currentUri = it },
                    onOpenCategory = { requestedMediaFilter = it; selectedTab = "空间" },
                    onPlayHistory = { currentUri = it }
                )
            }
        }
    }

    selectedSetting?.let { setting ->
        val choices = when (setting) {
            "解码方式" -> listOf("自动" to "auto-safe", "硬件解码" to "mediacodec-copy", "软件解码" to "no")
            "字幕设置" -> listOf("较小" to "0.8", "标准" to "1.0", "较大" to "1.3", "特大" to "1.6")
            "音频设置" -> listOf("自动选择音轨" to "auto", "优先立体声" to "stereo", "保持原始声道" to "original")
            "播放速度" -> listOf("0.75 倍" to "0.75", "正常 1.0 倍" to "1.0", "1.25 倍" to "1.25", "1.5 倍" to "1.5", "2.0 倍" to "2.0")
            else -> listOf("自动画面比例" to "no", "强制 16:9" to "16:9", "强制 4:3" to "4:3")
        }
        val prefKey = when (setting) {
            "解码方式" -> "hwdec"
            "字幕设置" -> "sub-scale"
            "音频设置" -> "audio-channel"
            "播放速度" -> "speed"
            else -> "video-aspect-override"
        }
        val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE)
        val current = prefs.getString(prefKey, null)
        AlertDialog(
            onDismissRequest = { selectedSetting = null },
            title = { Text(setting) },
            text = {
                Column {
                    choices.forEach { choice ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                prefs.edit().putString(prefKey, choice.second).apply()
                                selectedSetting = null
                            }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = current == choice.second, onClick = {
                                prefs.edit().putString(prefKey, choice.second).apply()
                                selectedSetting = null
                            })
                            Spacer(Modifier.width(8.dp))
                            Text(choice.first, color = Color.White)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedSetting = null }) { Text("完成") } },
            containerColor = Panel,
            titleContentColor = Color.White,
            textContentColor = Muted
        )
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("打开网络媒体") },
            text = {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("HTTP / HTTPS / FTP 地址") },
                    placeholder = { Text("https://example.com/video.mp4") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = url.trim()
                    if (value.startsWith("http://") || value.startsWith("https://") || value.startsWith("ftp://")) {
                        currentUri = value
                        showUrlDialog = false
                    }
                }) { Text("播放") }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) { Text("取消") }
            },
            containerColor = Panel,
            titleContentColor = Color.White,
            textContentColor = Muted
        )
    }
}

@Composable
private fun HomeScreen(
    modifier: Modifier = Modifier,
    onOpenUrl: () -> Unit,
    onOpenLocal: () -> Unit,
    onPlayDemo: (String) -> Unit,
    onOpenCategory: (String) -> Unit = {},
    onPlayHistory: (String) -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val recentPrefs = remember { context.getSharedPreferences("recent_playback", android.content.Context.MODE_PRIVATE) }
    var recentUri by remember { mutableStateOf(recentPrefs.getString("uri", null)) }
    var recentName by remember { mutableStateOf(recentPrefs.getString("name", "最近播放")) }
    var recentPosition by remember { mutableFloatStateOf(recentPrefs.getFloat("position", 0f)) }
    LaunchedEffect(Unit) {
        recentUri = recentPrefs.getString("uri", null)
        recentName = recentPrefs.getString("name", "最近播放")
        recentPosition = recentPrefs.getFloat("position", 0f)
    }
    val spacePrefs = remember { context.getSharedPreferences("media_spaces", android.content.Context.MODE_PRIVATE) }
    var customSpaces by remember { mutableStateOf(spacePrefs.getStringSet("custom", emptySet())?.toList() ?: emptyList()) }
    var addSpace by remember { mutableStateOf(false) }
    var spaceName by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(readPlaybackHistory(recentPrefs.getString("items", "[]"))) }
    var showHistory by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("MyPlayer", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold)
                Text("让每一部影片，都有自己的空间", color = Muted, fontSize = 12.sp)
            }
            Image(
                painter = painterResource(id = R.drawable.ic_launcher_vector),
                contentDescription = "MyPlayer",
                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(15.dp))
            )
        }

        Spacer(Modifier.height(26.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("继续播放", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("播放记录  ›", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { history = readPlaybackHistory(recentPrefs.getString("items", "[]")); showHistory = true }.padding(6.dp))
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF263C48), Color(0xFF18232D), Panel)))
                .clickable { if (recentUri != null) onPlayDemo(recentUri!!) else onOpenLocal() }.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PosterArt("RECENT", Modifier.width(104.dp).height(126.dp), 0)
            Spacer(Modifier.width(15.dp))
            Column(Modifier.weight(1f)) {
                Text(recentName ?: "媒体库尚未建立", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(5.dp))
                Text(if (recentUri != null) "上次播放至 ${formatMediaDuration((recentPosition * 1000).toLong())}，点击继续播放。" else "选择本地视频，或打开网络媒体开始播放。", color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(14.dp))
                val progress = (recentPosition / recentPrefs.getFloat("duration", 0f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = .14f))) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(Accent))
                }
                Spacer(Modifier.height(12.dp))
                Text(if (recentUri != null) "继续播放  →" else "浏览媒体  →", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(25.dp))
        Text("媒体来源", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SourceCard("本地视频", "设备与文件夹", "▤", Modifier.weight(1f), onOpenLocal)
            SourceCard("网络播放", "HTTP · HTTPS · FTP", "↗", Modifier.weight(1f), onOpenUrl)
        }

        Spacer(Modifier.height(26.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("媒体空间", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("探索你的影片", color = Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PosterItem("CINEMATIC", "电影与长片", 0) { onOpenCategory("电影") }
            PosterItem("SERIES", "剧集与连续播放", 1) { onOpenCategory("电视剧") }
            PosterItem("DOCUMENTARY", "纪录片", 2) { onOpenCategory("纪录片") }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("自定义分类", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("＋ 添加分类", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { addSpace = true }.padding(6.dp))
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf("全部媒体", "待整理") + customSpaces).forEach { name ->
                AssistChip(onClick = { if (name == "全部媒体") onOpenCategory("全部") else onOpenCategory(name) }, label = { Text(name) })
            }
        }

        Spacer(Modifier.height(25.dp))
        Text("专业播放", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(horizontal = 16.dp)
        ) {
            listOf(
                "◈" to "硬件 / 软件解码",
                "▤" to "字幕与多音轨",
                "◷" to "播放速度与画面比例",
                "⌘" to "mpv.conf 高级参数"
            ).forEachIndexed { index, item ->
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.first, color = Accent, fontSize = 17.sp, modifier = Modifier.width(34.dp))
                    Text(item.second, color = Color(0xFFD9E1E8), fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("›", color = Muted, fontSize = 22.sp)
                }
                if (index != 3) HorizontalDivider(color = Color.White.copy(alpha = .06f))
            }
        }
    }
    if (showHistory) {
        AlertDialog(onDismissRequest = { showHistory = false }, title = { Text("播放记录") },
            text = { Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (history.isEmpty()) Text("还没有播放记录", color = Muted)
                history.forEach { item -> Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { showHistory = false; onPlayHistory(item.first) }) { Text(item.second, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("播放至 ${formatMediaDuration((item.third * 1000).toLong())}", color = Muted, fontSize = 11.sp) }
                    Text("×", color = Color(0xFFFF8888), fontSize = 22.sp, modifier = Modifier.clickable { history = history.filterNot { it.first == item.first }; recentPrefs.edit().putString("items", writePlaybackHistory(history)).apply() }.padding(10.dp))
                }; HorizontalDivider(color = Color.White.copy(alpha = .07f)) }
            } }, confirmButton = { TextButton(onClick = { history = emptyList(); recentPrefs.edit().putString("items", "[]").apply() }) { Text("清空记录") } }, dismissButton = { TextButton(onClick = { showHistory = false }) { Text("关闭") } }, containerColor = Panel)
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
}

private fun readPlaybackHistory(raw: String?): List<Triple<String, String, Float>> = runCatching {
    val array = org.json.JSONArray(raw ?: "[]")
    (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let { Triple(it.optString("uri"), it.optString("name"), it.optDouble("position", 0.0).toFloat()) } }.filter { it.first.isNotBlank() }
}.getOrDefault(emptyList())

private fun writePlaybackHistory(items: List<Triple<String, String, Float>>): String = org.json.JSONArray().apply { items.forEach { put(org.json.JSONObject().put("uri", it.first).put("name", it.second).put("position", it.third.toDouble())) } }.toString()

@Composable
private fun PosterItem(label: String, title: String, variant: Int, onClick: () -> Unit) {
    Column(Modifier.width(142.dp).clickable { onClick() }) {
        PosterArt(label, Modifier.fillMaxWidth().height(178.dp), variant)
        Spacer(Modifier.height(8.dp))
        Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text("等待添加内容", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun PosterArt(label: String, modifier: Modifier, variant: Int) {
    val palettes = listOf(
        listOf(Color(0xFF456B70), Color(0xFF172D3A), Color(0xFF101820)),
        listOf(Color(0xFF8A7058), Color(0xFF3A3540), Color(0xFF171B24)),
        listOf(Color(0xFF526B80), Color(0xFF26384B), Color(0xFF111923))
    )
    Box(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(palettes[variant % palettes.size])),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(.48f).align(Alignment.BottomCenter)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .42f)))))
        Text(label, color = Color.White.copy(alpha = .88f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
    }
}

@Composable
private fun SourceCard(title: String, subtitle: String, icon: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(Panel).clickable { onClick() }.padding(15.dp)
    ) {
        Text(icon, color = Accent, fontSize = 24.sp)
        Spacer(Modifier.height(14.dp))
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, color = Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileSection(
    modifier: Modifier = Modifier, media: List<LibraryMedia>, status: String,
    onScan: () -> Unit, onPick: () -> Unit, onPlay: (String) -> Unit, initialFilter: String = "全部"
) {
    var filter by remember(initialFilter) { mutableStateOf(initialFilter) }
    val context = LocalContext.current
    var searchText by remember { mutableStateOf("") }
    val categoryPrefs = remember { context.getSharedPreferences("media_spaces", android.content.Context.MODE_PRIVATE) }
    val customCategories = remember { categoryPrefs.getStringSet("custom", emptySet())?.toList() ?: emptyList() }
    val assignmentPrefs = remember { context.getSharedPreferences("media_space_assignments", android.content.Context.MODE_PRIVATE) }
    var assignmentVersion by remember { mutableIntStateOf(0) }
    val excludedPrefs = remember { context.getSharedPreferences("media_library", android.content.Context.MODE_PRIVATE) }
    var excludedFolders by remember { mutableStateOf(excludedPrefs.getStringSet("excluded_folders", emptySet())?.toSet() ?: emptySet()) }
    var folderAction by remember { mutableStateOf<String?>(null) }
    var fileAction by remember { mutableStateOf<LibraryMedia?>(null) }
    var deleteMessage by remember { mutableStateOf<String?>(null) }
    val deleteLauncher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            deleteMessage = "删除已完成"
            onScan()
        } else {
            deleteMessage = "系统未授权删除"
        }
    }
    fun requestDelete(uris: List<String>) {
        val parsed = uris.map { android.net.Uri.parse(it) }
        if (parsed.isEmpty()) return
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val request = MediaStore.createDeleteRequest(context.contentResolver, parsed)
                deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
            } else if (android.os.Build.VERSION.SDK_INT == 29) {
                for (uri in parsed) {
                    try {
                        context.contentResolver.delete(uri, null, null)
                    } catch (security: android.app.RecoverableSecurityException) {
                        deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(security.userAction.actionIntent.intentSender).build())
                        return
                    }
                }
                deleteMessage = "删除已完成"
                onScan()
            } else {
                var deleted = 0
                parsed.forEach { deleted += context.contentResolver.delete(it, null, null) }
                deleteMessage = if (deleted > 0) "删除已完成" else "没有删除任何文件"
                onScan()
            }
        } catch (e: Exception) {
            deleteMessage = "无法删除：${e.localizedMessage ?: e.javaClass.simpleName}"
        }
    }
    var expandedFolders by remember(media) { mutableStateOf(setOf("媒体")) }
    val grouped = remember(media, filter, excludedFolders, searchText, assignmentVersion) {
        media.asSequence()
            .filter { item -> item.folder !in excludedFolders }
            .filter { item -> searchText.isBlank() || item.name.contains(searchText.trim(), ignoreCase = true) }
            .filter { item ->
                if (filter in customCategories) filter in (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet()) else if (filter == "待整理") (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet()).isEmpty() else when (filter) {
                    "视频" -> item.mime.startsWith("video/")
                    "音频" -> item.mime.startsWith("audio/")
                    "电影" -> item.mime.startsWith("video/") && item.duration >= 3_600_000L
                    "电视剧" -> item.mime.startsWith("video/") && item.duration in 1 until 3_600_000L
                    "纪录片" -> item.mime.startsWith("video/")
                    else -> true
                }
            }
            .groupBy { "媒体" }
            .toSortedMap()
    }
    val visibleCount = remember(grouped) { grouped.values.sumOf { it.size } }
    Column(modifier.fillMaxSize().background(Bg).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("媒体文件", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text(status, color = Muted, fontSize = 11.sp)
            }
            Text("扫描", color = Accent, modifier = Modifier.clickable { onScan() }.padding(10.dp))
            Text("＋", color = Accent, fontSize = 23.sp, modifier = Modifier.clickable { onPick() }.padding(8.dp))
        }
        OutlinedTextField(value = searchText, onValueChange = { searchText = it }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true, placeholder = { Text("搜索媒体名称") }, leadingIcon = { Text("⌕") })
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            (listOf("全部", "视频", "音频", "电影", "电视剧", "纪录片") + customCategories).forEach { value ->
                FilterChip(selected = filter == value, onClick = { filter = value }, label = { Text(value) })
            }
        }
        if (visibleCount == 0) {
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(if (media.isEmpty()) "尚未发现媒体文件" else "此分类没有媒体文件", color = Color.White, fontSize = 18.sp)
                Text("允许访问媒体后会自动扫描设备中的视频和音频。", color = Muted, fontSize = 12.sp)
                Button(onClick = onScan) { Text("重新扫描") }
                TextButton(onClick = onPick) { Text("从文件管理器添加") }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                grouped.forEach { (folder, folderItems) ->
                    item(key = "folder:$folder") {
                        Row(
                            Modifier.fillMaxWidth().combinedClickable(onClick = { expandedFolders = if (folder in expandedFolders) expandedFolders - folder else expandedFolders + folder }, onLongClick = { folderAction = folder }).padding(top = 14.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(if (folder in expandedFolders) "📂" else "📁", color = Accent, fontSize = 25.sp, modifier = Modifier.width(36.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(folder, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${folderItems.size} 项", color = Muted, fontSize = 11.sp)
                        }
                    }
                    if (folder in expandedFolders) items(folderItems, key = { it.uri }) { item ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Panel)
                                .combinedClickable(onClick = { onPlay(item.uri) }, onLongClick = { fileAction = item })
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(if (item.mime.startsWith("audio/")) "♫" else "▶", color = Accent, modifier = Modifier.width(34.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (item.mime.startsWith("audio/")) "音频" else "视频", color = Muted, fontSize = 10.sp)
                            }
                            Text(formatMediaDuration(item.duration), color = Muted, fontSize = 10.sp)
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = .06f))
                    }
                }
            }
        }
    }
    deleteMessage?.let { message -> AlertDialog(onDismissRequest = { deleteMessage = null }, title = { Text("文件操作") }, text = { Text(message) }, confirmButton = { TextButton(onClick = { deleteMessage = null }) { Text("确定") } }, containerColor = Panel) }
    folderAction?.let { folder -> AlertDialog(onDismissRequest = { folderAction = null }, title = { Text("文件夹操作") }, text = { Text(folder) }, confirmButton = { TextButton(onClick = { val uris = media.filter { it.folder == folder }.map { it.uri }; folderAction = null; requestDelete(uris) }) { Text("删除文件夹内容", color = Color(0xFFFF7777)) } }, dismissButton = { Row { TextButton(onClick = { val updated = excludedFolders + folder; excludedFolders = updated; excludedPrefs.edit().putStringSet("excluded_folders", updated).apply(); folderAction = null }) { Text("排除此文件夹") }; TextButton(onClick = { folderAction = null }) { Text("取消") } } }, containerColor = Panel, titleContentColor = Color.White, textContentColor = Muted) }
    fileAction?.let { item ->
        AlertDialog(
            onDismissRequest = { fileAction = null },
            title = { Text("媒体操作") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(item.name, color = Muted, fontSize = 12.sp)
                    Text("加入自定义分类", color = Accent, modifier = Modifier.padding(vertical = 8.dp))
                    customCategories.forEach { category ->
                        val selected = category in (assignmentPrefs.getStringSet(item.uri, emptySet()) ?: emptySet())
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = selected,
                                onCheckedChange = { checked ->
                                    updateMediaCategory(context, item.uri, category, checked)
                                    assignmentVersion++
                                }
                            )
                            Text(category, color = Color.White, modifier = Modifier.clickable {
                                updateMediaCategory(context, item.uri, category, !selected)
                                assignmentVersion++
                            })
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { fileAction = null }) { Text("完成") } },
            dismissButton = { TextButton(onClick = { fileAction = null; requestDelete(listOf(item.uri)) }) { Text("删除文件", color = Color(0xFFFF7777)) } },
            containerColor = Panel,
            titleContentColor = Color.White,
            textContentColor = Muted
        )
    }

}

private fun updateMediaCategory(context: android.content.Context, uri: String, category: String, enabled: Boolean) {
    val prefs = context.getSharedPreferences("media_space_assignments", android.content.Context.MODE_PRIVATE)
    val categories = (prefs.getStringSet(uri, emptySet()) ?: emptySet()).toMutableSet()
    if (enabled) categories.add(category) else categories.remove(category)
    prefs.edit().putStringSet(uri, categories).apply()
}

private fun scanMediaLibrary(context: android.content.Context): List<LibraryMedia> {
    val result = mutableListOf<LibraryMedia>()
    val collection = MediaStore.Files.getContentUri("external")
    val projection = arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.Video.VideoColumns.DURATION, MediaStore.Files.FileColumns.MEDIA_TYPE)
    val selection = MediaStore.Files.FileColumns.MEDIA_TYPE + "=? OR " + MediaStore.Files.FileColumns.MEDIA_TYPE + "=?"
    val args = arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(), MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString())
    runCatching {
        context.contentResolver.query(collection, projection, selection, args, MediaStore.MediaColumns.DATE_MODIFIED + " DESC")?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val pathCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            val durationCol = cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: "未命名媒体"
                val mime = cursor.getString(mimeCol) ?: ""
                val folder = if (pathCol >= 0) cursor.getString(pathCol)?.trimEnd('/') ?: "设备媒体" else "设备媒体"
                val duration = if (durationCol >= 0) cursor.getLong(durationCol) else 0L
                val mediaTypeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val mediaType = cursor.getInt(mediaTypeCol)
                val mediaCollection = when (mediaType) {
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    else -> null
                }
                if (mediaCollection != null) {
                    val uri = android.content.ContentUris.withAppendedId(mediaCollection, id).toString()
                    result.add(LibraryMedia(uri, name, folder, mime, duration))
                }
            }
        }
    }
    return result
}

private fun formatMediaDuration(ms: Long): String {
    val seconds = ms / 1000
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
private fun SettingsSection(modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    Column(modifier.fillMaxSize().background(Bg).padding(20.dp)) {
        Text("播放设置", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("播放器偏好与高级选项", color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(22.dp))
        listOf("解码方式" to "硬件解码 / 软件解码", "字幕设置" to "字幕轨道与显示样式", "音频设置" to "音轨与音频输出", "播放速度" to "默认倍速", "高级设置" to "mpv.conf 参数").forEach { item ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel)
                    .clickable { onSelect(item.first) }.padding(17.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(item.first, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(item.second, color = Muted, fontSize = 11.sp)
                }
                Text("›", color = Accent, fontSize = 24.sp)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
