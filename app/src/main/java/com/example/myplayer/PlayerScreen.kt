package com.example.myplayer

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.myplayer.player.MpvPlayer
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(uri: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val player = remember { MpvPlayer() }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(true) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }

    DisposableEffect(player, uri) {
        ready = player.initialize(context)
        if (ready) player.play(uri)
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

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Text("‹ 返回") }
            Text("MyPlayer", color = Color.White)
        }

        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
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

        if (!ready) {
            Text("libmpv 初始化失败，请查看运行日志。", color = Color.Red, modifier = Modifier.padding(12.dp))
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Slider(
                value = if (duration > 0f) position.coerceIn(0f, duration) else 0f,
                onValueChange = { position = it },
                onValueChangeFinished = { player.seekTo(position.toDouble()) },
                valueRange = 0f..(duration.takeIf { it > 0f } ?: 1f),
                enabled = ready && duration > 0f
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(formatTime(position), color = Color.LightGray)
                TextButton(
                    enabled = ready,
                    onClick = {
                        playing = !playing
                        player.setPaused(!playing)
                    }
                ) { Text(if (playing) "暂停" else "播放") }
                Text(formatTime(duration), color = Color.LightGray)
            }
        }
        Text(
            uri,
            color = Color.Gray,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
        )
    }
}

private fun formatTime(seconds: Float): String {
    if (!seconds.isFinite() || seconds < 0f) return "00:00"
    val total = seconds.toInt()
    return "%02d:%02d".format(total / 60, total % 60)
}
