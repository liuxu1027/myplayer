package com.example.myplayer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

/** Basic picture adjustments; PlayerScreen owns state, mpv writes and persistence. */
@Composable
internal fun PlayerPictureBasicControls(
    brightness: Float, contrast: Float, saturation: Float, gamma: Float, hue: Float, panscan: Float,
    onBrightnessChange: (Float) -> Unit, onBrightnessSave: () -> Unit,
    onContrastChange: (Float) -> Unit, onContrastSave: () -> Unit,
    onSaturationChange: (Float) -> Unit, onSaturationSave: () -> Unit,
    onGammaChange: (Float) -> Unit, onGammaSave: () -> Unit,
    onHueChange: (Float) -> Unit, onHueSave: () -> Unit,
    onPanscanChange: (Float) -> Unit, onPanscanSave: () -> Unit,
    videoRotate: Int, onVideoRotateChange: (Int) -> Unit,
    deinterlaceOn: Boolean, onDeinterlaceToggle: () -> Unit,
    debandOn: Boolean, onDebandToggle: () -> Unit,
    sharpness: Float, onSharpnessChange: (Float) -> Unit, onSharpnessSave: () -> Unit
) {
    Text("画面调整", color = PlayerAccent, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    Text("亮度：${brightness.toInt()}", color = AppTheme.colors.text)
    ThinSlider(value = brightness, onValueChange = onBrightnessChange, valueRange = -100f..100f, onValueChangeFinished = onBrightnessSave)
    Text("对比度：${contrast.toInt()}", color = AppTheme.colors.text)
    ThinSlider(value = contrast, onValueChange = onContrastChange, valueRange = -100f..100f, onValueChangeFinished = onContrastSave)
    Text("饱和度：${saturation.toInt()}", color = AppTheme.colors.text)
    ThinSlider(value = saturation, onValueChange = onSaturationChange, valueRange = -100f..100f, onValueChangeFinished = onSaturationSave)
    Text("伽马：${gamma.toInt()}", color = AppTheme.colors.text)
    ThinSlider(value = gamma, onValueChange = onGammaChange, valueRange = -100f..100f, onValueChangeFinished = onGammaSave)
    Text("色调：${hue.toInt()}", color = AppTheme.colors.text)
    ThinSlider(value = hue, onValueChange = onHueChange, valueRange = -100f..100f, onValueChangeFinished = onHueSave)
    Text("铺满：${"%.2f".format(Locale.US, panscan)}", color = AppTheme.colors.text)
    ThinSlider(value = panscan, onValueChange = onPanscanChange, valueRange = 0f..1f, onValueChangeFinished = onPanscanSave)
    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
    Text("旋转", color = PlayerAccent, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(0, 90, 180, 270).forEach { deg ->
            TextButton(onClick = { onVideoRotateChange(deg) }) {
                Text("${deg}°", color = if (videoRotate == deg) PlayerAccent else AppTheme.colors.text)
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
    Text("其他", color = PlayerAccent, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth().clickable(onClick = onDeinterlaceToggle).padding(vertical = 10.dp)) {
        Text(if (deinterlaceOn) "✓ 去隔行" else "□ 去隔行", color = AppTheme.colors.text)
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onDebandToggle).padding(vertical = 10.dp)) {
        Text(if (debandOn) "✓ 去色带" else "□ 去色带", color = AppTheme.colors.text)
    }
    Text("锐化：${"%.1f".format(Locale.US, sharpness)}", color = AppTheme.colors.text)
    ThinSlider(value = sharpness, onValueChange = onSharpnessChange, valueRange = 0f..1.5f, onValueChangeFinished = onSharpnessSave)
}
