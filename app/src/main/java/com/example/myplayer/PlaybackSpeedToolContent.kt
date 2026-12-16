package com.example.myplayer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PlaybackSpeedToolContent(
    speedLabel: String,
    onPlaybackSpeedChange: (String) -> Unit,
    onPlaybackSpeedSave: () -> Unit,
    longPressSpeed: String,
    onLongPressSpeedChange: (String) -> Unit,
    onLongPressSpeedSave: () -> Unit
) {
    val playbackSpeed = (speedLabel.toFloatOrNull() ?: 1f).coerceIn(0.5f, 3f)
    Text(
        "播放速度：${String.format(java.util.Locale.US, "%.2f", playbackSpeed).trimEnd('0').trimEnd('.')}×",
        color = AppTheme.colors.text,
        fontSize = 15.sp
    )
    Slider(
        value = playbackSpeed,
        onValueChange = { value ->
            onPlaybackSpeedChange(String.format(java.util.Locale.US, "%.2f", value).trimEnd('0').trimEnd('.'))
        },
        valueRange = 0.5f..3f,
        steps = 9,
        onValueChangeFinished = onPlaybackSpeedSave
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("0.5×", color = Muted, fontSize = 11.sp)
        Text("3.0×", color = Muted, fontSize = 11.sp)
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = AppTheme.colors.text.copy(alpha = .15f))
    val adjustableLongPressSpeed = (longPressSpeed.toFloatOrNull() ?: 2f).coerceIn(1.5f, 8f)
    PlayerSettingsSectionHeader("长按倍速（按住画面加速，松手恢复）")
    Text(
        "当前：${String.format(java.util.Locale.US, "%.1f", adjustableLongPressSpeed)}×",
        color = AppTheme.colors.text,
        fontSize = 14.sp
    )
    Slider(
        value = adjustableLongPressSpeed,
        onValueChange = { value -> onLongPressSpeedChange(String.format(java.util.Locale.US, "%.1f", value)) },
        valueRange = 1.5f..8f,
        steps = 12,
        onValueChangeFinished = onLongPressSpeedSave
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("1.5×", color = Muted, fontSize = 11.sp)
        Text("8.0×", color = Muted, fontSize = 11.sp)
    }
}
