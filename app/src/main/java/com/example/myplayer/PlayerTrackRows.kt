package com.example.myplayer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.myplayer.player.MediaTrack

/** Shared track-row UI for the audio and subtitle selection panels. */
@Composable
internal fun PlayerTrackRows(
    tracks: List<MediaTrack>,
    emptyText: String,
    onSelect: (MediaTrack) -> Unit,
    label: (MediaTrack) -> String
) {
    if (tracks.isEmpty()) Text(emptyText, color = PlayerMuted)
    else tracks.forEach { track ->
        Row(Modifier.fillMaxWidth().clickable { onSelect(track) }.padding(vertical = 10.dp)) {
            Text(label(track), color = if (track.selected) PlayerAccent else AppTheme.colors.text)
        }
    }
}
