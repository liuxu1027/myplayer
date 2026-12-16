package com.example.myplayer

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Shared section heading used by the player settings panels.
 *
 * Keeping section presentation in one place makes the subtitle, advanced-video,
 * and audio settings panels consistent while leaving their existing state,
 * mpv bindings, and persisted preference keys untouched.
 */
@Composable
internal fun PlayerSettingsSectionHeader(title: String) {
    Text(
        text = title,
        color = PlayerAccent,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 2.dp)
    )
}
