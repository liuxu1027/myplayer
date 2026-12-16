package com.example.myplayer

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.example.myplayer.player.MpvPlayer
import kotlinx.coroutines.delay

/** Owns immersive system-bar and keep-screen-on behavior while playback is visible. */
@Composable
internal fun PlayerImmersiveModeEffect(activity: Activity?, view: View) {
    DisposableEffect(activity, view) {
        val window = activity?.window
        val decor = window?.decorView
        val oldVisibility = decor?.systemUiVisibility ?: 0
        if (decor != null) {
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            if (decor != null) {
                @Suppress("DEPRECATION")
                decor.systemUiVisibility = oldVisibility
            }
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

/** Keeps the existing lock-screen policy isolated from the player UI. */
@Composable
internal fun PlayerScreenLockEffect(
    context: Context,
    player: MpvPlayer,
    isPlaying: Boolean,
    backgroundAudio: Boolean,
    onPlayingChanged: (Boolean) -> Unit
) {
    val latestPlaying = rememberUpdatedState(isPlaying)
    val latestBackgroundAudio = rememberUpdatedState(backgroundAudio)
    val latestOnPlayingChanged = rememberUpdatedState(onPlayingChanged)
    DisposableEffect(player, context) {
        var resumeAfterUnlock = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        resumeAfterUnlock = latestPlaying.value && !latestBackgroundAudio.value
                        if (resumeAfterUnlock) {
                            player.setPaused(true)
                            latestOnPlayingChanged.value(false)
                        }
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        if (resumeAfterUnlock) {
                            player.setPaused(false)
                            latestOnPlayingChanged.value(true)
                            resumeAfterUnlock = false
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        androidx.core.content.ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
}

/** Player gesture brightness is temporary; PiP must use the system brightness. */
@Composable
internal fun PlayerPipBrightnessEffect(
    pipMode: Boolean,
    activity: Activity?,
    brightness: Float
) {
    var wasPip by remember { mutableStateOf(false) }
    LaunchedEffect(pipMode) {
        val window = activity?.window ?: return@LaunchedEffect
        if (pipMode && !wasPip) {
            val attrs = window.attributes
            attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = attrs
        } else if (!pipMode && wasPip) {
            val attrs = window.attributes
            attrs.screenBrightness = brightness
            window.attributes = attrs
        }
        wasPip = pipMode
    }
}

/** Restores automatic orientation only when leaving the player, not between queued videos. */
@Composable
internal fun PlayerOrientationRestoreEffect(activity: Activity?) {
    DisposableEffect(Unit) {
        onDispose {
            activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

/** Groups control timeout, drag cleanup, expanded-menu timeout and its back handling. */
@Composable
internal fun PlayerControlsAutoHideEffects(
    controlsVisible: Boolean,
    playing: Boolean,
    infoPanelVisible: Boolean,
    moreExpanded: Boolean,
    moreSub: String?,
    scrubbing: Boolean,
    onControlsVisibleChanged: (Boolean) -> Unit,
    onScrubbingChanged: (Boolean) -> Unit,
    onScrubPreviewTimeChanged: (Float) -> Unit,
    onMoreExpandedChanged: (Boolean) -> Unit,
    onMoreSubChanged: (String?) -> Unit
) {
    LaunchedEffect(controlsVisible, playing, infoPanelVisible, moreExpanded, scrubbing) {
        if (controlsVisible && playing && !infoPanelVisible && !moreExpanded && !scrubbing) {
            delay(4500)
            onControlsVisibleChanged(false)
        }
    }
    LaunchedEffect(controlsVisible, scrubbing) {
        if (!controlsVisible && scrubbing) {
            onScrubbingChanged(false)
            onScrubPreviewTimeChanged(-1f)
        }
    }
    LaunchedEffect(moreExpanded, moreSub) {
        if (moreExpanded) {
            delay(5000)
            onMoreExpandedChanged(false)
            onMoreSubChanged(null)
        }
    }
    BackHandler(enabled = moreExpanded) {
        onMoreExpandedChanged(false)
        onMoreSubChanged(null)
    }
}
