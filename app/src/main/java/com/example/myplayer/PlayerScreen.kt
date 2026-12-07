package com.example.myplayer

import android.view.Surface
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
import androidx.compose.runtime.LaunchedEffect

@Composable
fun PlayerScreen(uri: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val player = remember { MpvPlayer() }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(true) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }
    var surfaceView by remember { mutableStateOf<SurfaceView?>(null) }

    DisposableEffect(player) {
        ready = player.initialize(context)
        if (ready) player.play(uri)
        onDispose { player.release() }
    }

    AndroidView(
        modifier = Modifier.fillMaxWidth().weight(1f),
        factory = { ctx ->
            SurfaceView(ctx).also { view ->
                surfaceView = view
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

    LaunchedEffect(ready) {
        while (ready) {
            val d = player.duration()
            val p = player.timePosition()
            if (d > 0) duration = d.toFloat()
            if (p >= 0) position = p.toFloat()
            delay(500)
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text("MyPlayer", color = Color.White)
        }
        // Video surface is hosted in the remaining area below the controls.
    }
}
