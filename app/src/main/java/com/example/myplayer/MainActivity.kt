package com.example.myplayer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF101318)
private val Panel = Color(0xFF1B222B)
private val Accent = Color(0xFF72D5C2)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent?.dataString
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Accent, background = Bg, surface = Panel,
                onBackground = Color.White, onSurface = Color.White
            )) {
                MyPlayerApp(initialUri = incoming)
            }
        }
    }
}

@Composable
private fun MyPlayerApp(initialUri: String?) {
    var selectedTab by remember { mutableStateOf("首页") }
    var currentUri by remember { mutableStateOf(initialUri) }
    var showUrlDialog by remember { mutableStateOf(false) }

    if (currentUri != null) {
        PlayerPlaceholder(uri = currentUri!!, onBack = { currentUri = null })
    } else {
        Scaffold(containerColor = Bg, bottomBar = {
            NavigationBar(containerColor = Panel) {
                listOf("首页", "文件", "网络", "设置").forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = {
                            selectedTab = tab
                            if (tab == "网络") showUrlDialog = true
                        },
                        icon = { Text(when(tab) { "首页" -> "⌂"; "文件" -> "▤"; "网络" -> "↗"; else -> "⚙" }) },
                        label = { Text(tab) }
                    )
                }
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(18.dp)) {
                Text("MyPlayer", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text("媒体库  ·  专业播放", color = Accent, fontSize = 13.sp)
                Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FeatureCard("本地视频", "扫描设备中的视频", Modifier.weight(1f)) { selectedTab = "文件" }
                    FeatureCard("打开网络", "输入媒体 URL", Modifier.weight(1f)) { showUrlDialog = true }
                }
                Spacer(Modifier.height(22.dp))
                Text("最近播放", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier.fillMaxWidth().height(150.dp)
                        .background(Panel, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("播放记录将在接入媒体库后显示", color = Color.LightGray)
                }
                Spacer(Modifier.height(22.dp))
                Text("专业功能", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                listOf("硬件 / 软件解码", "字幕与多音轨", "播放速度与画面比例", "mpv.conf 高级参数").forEach {
                    Text("•  $it", color = Color(0xFFD0D6DE), modifier = Modifier.padding(vertical = 6.dp))
                }
                if (selectedTab == "文件") {
                    Spacer(Modifier.height(12.dp))
                    Text("文件浏览器将在下一阶段接入 Android SAF。", color = Color.LightGray)
                }
                if (selectedTab == "设置") {
                    Spacer(Modifier.height(12.dp))
                    Text("高级播放设置将在 libmpv 接入后启用。", color = Color.LightGray)
                }
            }
        }
    }

    if (showUrlDialog) {
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("打开网络媒体") },
            text = {
                OutlinedTextField(
                    value = url, onValueChange = { url = it },
                    label = { Text("HTTP / HTTPS / FTP URL") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("ftp://")) {
                        currentUri = url
                        showUrlDialog = false
                    }
                }) { Text("打开") }
            },
            dismissButton = { TextButton(onClick = { showUrlDialog = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun FeatureCard(title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.background(Panel, RoundedCornerShape(18.dp)).clickable { onClick() }.padding(14.dp)
    ) {
        Text(title, color = Color.White, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(subtitle, color = Color.LightGray, fontSize = 12.sp)
    }
}

@Composable
private fun PlayerPlaceholder(uri: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("‹ 返回", color = Accent, modifier = Modifier.clickable { onBack() })
            Spacer(Modifier.width(18.dp))
            Text("正在准备播放", color = Color.White, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("MPV 引擎尚未接入", color = Color.White, fontSize = 20.sp)
                Spacer(Modifier.height(8.dp))
                Text(uri, color = Color.LightGray, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))
                Text("当前是 UI / CI 起始骨架，不会实际解码视频。", color = Accent, fontSize = 12.sp)
            }
        }
        Text("播放控制 · 字幕 · 音轨 · 倍速", color = Color.LightGray, modifier = Modifier.padding(18.dp))
    }
}
