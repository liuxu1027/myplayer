package com.example.myplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PlayerTransportControls(
    modifier: Modifier = Modifier,
    queueIndex: Int,
    queueSize: Int,
    playing: Boolean,
    position: Float,
    duration: Float,
    ready: Boolean,
    accentColor: Color,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onTogglePlayback: () -> Unit,
    onPositionChange: (Float) -> Unit,
    onSeekFinished: () -> Unit
) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                Text("◀|", color = Color.White, fontSize = 25.sp,
                    modifier = Modifier.clickable(enabled = queueIndex > 0, onClick = onPrevious).padding(12.dp))
            }
            Box(Modifier.size(62.dp).background(Color.Black.copy(alpha = .38f), CircleShape)
                .clickable(onClick = onTogglePlayback), contentAlignment = Alignment.Center) {
                Text(if (playing) "Ⅱ" else "▶", color = Color.White, fontSize = 29.sp)
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Text("|▶", color = Color.White, fontSize = 25.sp,
                    modifier = Modifier.clickable(enabled = queueIndex >= 0 && queueIndex < queueSize - 1, onClick = onNext).padding(12.dp))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatTime(position), color = Color.White, fontSize = 13.sp)
            Box(Modifier.weight(1f).height(28.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .42f)))
                val progressFrac = if (duration > 0f) (position / duration).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(3.dp), contentAlignment = Alignment.CenterStart) {
                    Box(Modifier.fillMaxWidth(progressFrac).height(3.dp).clip(RoundedCornerShape(2.dp)).background(accentColor)) {
                        Box(Modifier.size(4.dp, 14.dp).align(Alignment.CenterEnd).background(accentColor, RoundedCornerShape(2.dp)))
                    }
                }
                Slider(
                    value = if (duration > 0f) position.coerceIn(0f, duration) else 0f,
                    onValueChange = onPositionChange,
                    onValueChangeFinished = onSeekFinished,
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
}
