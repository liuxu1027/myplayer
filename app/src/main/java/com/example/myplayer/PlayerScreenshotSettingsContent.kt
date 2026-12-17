package com.example.myplayer

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/** Screenshot format and naming controls. State and persistence stay in PlayerScreen. */
@Composable
internal fun PlayerScreenshotSettingsContent(
    format: String,
    onFormatChange: (String) -> Unit,
    jpegQuality: Float,
    onJpegQualityChange: (Float) -> Unit,
    onJpegQualitySave: () -> Unit,
    pngCompression: Float,
    onPngCompressionChange: (Float) -> Unit,
    onPngCompressionSave: () -> Unit,
    template: String,
    onTemplateChange: (String) -> Unit,
    keyboardController: SoftwareKeyboardController?
) {
    Text("截屏", color = PlayerAccent, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    Text("格式", color = AppTheme.colors.text)
    AdvChipRow(listOf("png" to "png", "jpg" to "jpg", "webp" to "webp"), format, onFormatChange)
    Text("jpg 质量：${jpegQuality.toInt()}", color = AppTheme.colors.text)
    ThinSlider(value = jpegQuality, onValueChange = onJpegQualityChange, valueRange = 0f..100f, onValueChangeFinished = onJpegQualitySave)
    Text("png 压缩率：${pngCompression.toInt()}", color = AppTheme.colors.text)
    ThinSlider(value = pngCompression, onValueChange = onPngCompressionChange, valueRange = 0f..9f, onValueChangeFinished = onPngCompressionSave)
    Text("命名模板：留空用默认（%f=视频名 %w=宽 %h=高 %t=时间戳）", color = AppTheme.colors.text)
    OutlinedTextField(
        value = template,
        onValueChange = onTemplateChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text("%f_%t", color = PlayerMuted) },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = AppTheme.colors.text,
            unfocusedTextColor = AppTheme.colors.text,
            focusedBorderColor = PlayerAccent,
            unfocusedBorderColor = AppTheme.colors.text.copy(alpha = .3f),
            cursorColor = PlayerAccent
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { keyboardController?.hide() })
    )
}
