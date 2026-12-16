package com.example.myplayer

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Compact aspect-ratio and PiP actions shown at the lower-right of the player. */
@Composable
internal fun PlayerAspectPipControls(
    modifier: Modifier = Modifier,
    aspectLabel: String,
    onAspectClick: () -> Unit,
    onPipClick: () -> Unit
) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        FloatingPlayerButton(aspectLabel, "画面比例", onAspectClick)
        FloatingPlayerButton("▣", "画中画", onPipClick)
    }
}
