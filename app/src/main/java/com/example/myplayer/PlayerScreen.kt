package com.example.myplayer

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.myplayer.player.MpvPlayer
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(uri: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val player = remember { MpvPlayer() }
    BackHandler(enabled = true) { onBack() }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(true) }
    var controlsVisible by remember { mutableStateOf(true) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }

    DisposableEffect(player, uri) {
        ready = player.initialize(context)
        if (ready) {
            val prefs = context.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE)
            player.setProperty("hwdec", prefs.getString("hwdec", "auto-safe") ?: "auto-safe")
            player.setProperty("sub-scale", prefs.getString("sub-scale", "1.0") ?: "1.0")
            player.setProperty("speed", prefs.getString("speed", "1.0") ?: "1.0")
            player.setProperty("video-aspect-override", prefs.getString("video-aspect-override", "no") ?: "no")
            val audioMode = prefs.getString("audio-channel", "auto") ?: "auto"
            if (audioMode == "stereo") player.setProperty("audio-channels", "stereo")
            else if (audioMode == "original") player.setProperty("audio-channels", "auto")
            player.play(uri)
        }
        onDispose { player.release() }
    }

    LaunchedEffect(ready) {
        while (ready) {
            val d = player.duration()
            val p = player.timePosition()
            if (d > 0.0) duration = d.toFloat()
            if (p >= 0.0) position = p.toFloat().coerceAtMost(duration)
            delay(500)
        }
    }

    LaunchedEffect(controlsVisible, playing) {
        if (controlsVisible && playing) {
            delay(4500)
            controlsVisible = false
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures(onTap = { controlsVisible = !controlsVisible })
            },
            factory = { ctx ->
                SurfaceView(ctx).also { view ->
                    view.holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            player.setSurface(holder.surface)
                        }
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            player.setSurface(null)
                        }
                    })
                }
            }
        )

        if (controlsVisible) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .78f), Color.Transparent)))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("‹", color = Color.White, fontSize = 32.sp,
                        modifier = Modifier.clickable { onBack() }.padding(end = 14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("正在播放", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(uri.substringAfterLast('/').take(48), color = Color.LightGray, fontSize = 11.sp, maxLines = 1)
                    }
                    Text("⋮", color = Color.White, fontSize = 25.sp)
                }

                Spacer(Modifier.weight(1f))
                if (!ready) {
                    Text("libmpv 初始化失败，请检查运行日志", color = Color.White, modifier = Modifier.align(Alignment.CenterHorizontally).padding(12.dp))
                } else {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("−10", color = Color.White, fontSize = 13.sp, modifier = Modifier.clickable { player.seekTo((position - 10f).coerceAtLeast(0f).toDouble()) }.padding(16.dp))
                        Box(
                            Modifier.size(58.dp).background(Color.White.copy(alpha = .18f), CircleShape)
                                .clickable {
                                    playing = !playing
                                    player.setPaused(!playing)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(if (playing) "Ⅱ" else "▶", color = Color.White, fontSize = 24.sp)
                        }
                        Text("+10", color = Color.White, fontSize = 13.sp, modifier = Modifier.clickable { player.seekTo((position + 10f).coerceAtMost(duration).toDouble()) }.padding(16.dp))
                    }
                }

                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .88f))))
                        .padding(horizontal = 18.dp, vertical = 12.dp)
                ) {
                    Slider(
                        value = if (duration > 0f) position.coerceIn(0f, duration) else 0f,
                        onValueChange = { position = it },
                        onValueChangeFinished = { player.seekTo(position.toDouble()) },
                        valueRange = 0f..(duration.takeIf { it > 0f } ?: 1f),
                        enabled = ready && duration > 0f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color(0xFF83DCCB),
                            inactiveTrackColor = Color.White.copy(alpha = .28f)
                        )
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatTime(position), color = Color.White, fontSize = 11.sp)
                        Text(formatTime(duration), color = Color.White, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        PlayerTool("字幕")
                        PlayerTool("音轨")
                        PlayerTool("倍速")
                        PlayerTool("画面")
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerTool(label: String) {
    Text(label, color = Color.White.copy(alpha = .9f), fontSize = 12.sp,
        modifier = Modifier.clickable { }.padding(horizontal = 8.dp, vertical = 8.dp))
}

private fun formatTime(seconds: Float): String {
    if (!seconds.isFinite() || seconds < 0f) return "00:00"
    val total = seconds.toInt()
    return "%02d:%02d".format(total / 60, total % 60)
}
