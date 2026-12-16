package com.example.myplayer

import androidx.compose.runtime.Composable

/** Single boundary between app navigation and the playback feature. */
@Composable
internal fun PlayerEntry(
    uri: String,
    queue: List<String>,
    resumePositionMs: Long,
    onBack: () -> Unit,
    onSelectMedia: (String) -> Unit,
    onVideoAspectChanged: (android.util.Rational) -> Unit,
    onBackgroundAudioChanged: (Boolean) -> Unit,
    onPlayingChanged: (Boolean) -> Unit,
    pipAspectRatio: android.util.Rational
) {
    PlayerScreen(
        uri = uri,
        onBack = onBack,
        queue = queue,
        onSelectMedia = onSelectMedia,
        resumePositionMs = resumePositionMs,
        onVideoAspectChanged = onVideoAspectChanged,
        onBackgroundAudioChanged = onBackgroundAudioChanged,
        onPlayingChanged = onPlayingChanged,
        pipAspectRatio = pipAspectRatio
    )
}
