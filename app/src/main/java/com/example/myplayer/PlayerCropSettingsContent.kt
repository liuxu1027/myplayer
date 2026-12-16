package com.example.myplayer

import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Crop sliders; filter application and persistence are delegated to PlayerScreen. */
@Composable
internal fun PlayerCropSettingsContent(
    left: Float,
    right: Float,
    top: Float,
    bottom: Float,
    onLeftChange: (Float) -> Unit,
    onLeftSave: () -> Unit,
    onRightChange: (Float) -> Unit,
    onRightSave: () -> Unit,
    onTopChange: (Float) -> Unit,
    onTopSave: () -> Unit,
    onBottomChange: (Float) -> Unit,
    onBottomSave: () -> Unit
) {
    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = AppTheme.colors.text.copy(alpha = .15f))
    Text("裁剪", color = PlayerAccent, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    Text("左 ${left.toInt()}%　右 ${right.toInt()}%　上 ${top.toInt()}%　下 ${bottom.toInt()}%", color = AppTheme.colors.text)
    Text("左", color = AppTheme.colors.text)
    ThinSlider(value = left, onValueChange = onLeftChange, valueRange = 0f..20f, onValueChangeFinished = onLeftSave)
    Text("右", color = AppTheme.colors.text)
    ThinSlider(value = right, onValueChange = onRightChange, valueRange = 0f..20f, onValueChangeFinished = onRightSave)
    Text("上", color = AppTheme.colors.text)
    ThinSlider(value = top, onValueChange = onTopChange, valueRange = 0f..20f, onValueChangeFinished = onTopSave)
    Text("下", color = AppTheme.colors.text)
    ThinSlider(value = bottom, onValueChange = onBottomChange, valueRange = 0f..20f, onValueChangeFinished = onBottomSave)
}
