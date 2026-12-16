package com.example.myplayer

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** Shared step controls for subtitle delay and audio/video synchronization. */
@Composable
internal fun PlayerOffsetControls(
    title: String,
    offset: Float,
    unit: String,
    onOffsetChange: (Float) -> Unit,
    onReset: () -> Unit
) {
    Text(title, color = PlayerAccent, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    Text("时间偏移：${"%.1f".format(Locale.US, offset)} $unit", color = AppTheme.colors.text)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(-1f, -0.5f, -0.1f, 0.1f, 0.5f, 1f).forEach { delta ->
            TextButton(
                onClick = { onOffsetChange(delta) },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 2.dp)
            ) {
                Text(if (delta > 0) "+$delta" else "$delta", fontSize = 13.sp, maxLines = 1)
            }
        }
    }
    TextButton(onClick = onReset) { Text("重置同步") }
}
