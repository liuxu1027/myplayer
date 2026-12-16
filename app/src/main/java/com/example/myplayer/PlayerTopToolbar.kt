package com.example.myplayer

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.myplayer.player.MpvPlayer

/** Floating toolbar UI; playback state and side effects remain owned by PlayerScreen. */
@Composable
internal fun PlayerTopToolbar(
    speedLabel: String, moreExpanded: Boolean, moreSub: String?, landscape: Boolean,
    activity: Activity?, timerActive: Boolean, timerRemainingSec: Int, loopEnabled: Boolean,
    abStart: Float, abEnd: Float, position: Float, backgroundAudio: Boolean,
    leftHanded: Boolean, flipH: Boolean, flipV: Boolean, player: MpvPlayer,
    onMoreExpandedChange: (Boolean) -> Unit, onMoreSubChange: (String?) -> Unit,
    onLandscapeChange: (Boolean) -> Unit, onTimerSet: (Int) -> Unit, onTimerCancel: () -> Unit,
    onLoopChange: (Boolean) -> Unit, onAbStartChange: (Float) -> Unit, onAbEndChange: (Float) -> Unit,
    onGestureHint: (String) -> Unit, onTakeScreenshot: () -> Unit,
    onBackgroundAudioChange: (Boolean) -> Unit, onLeftHandedChange: (Boolean) -> Unit,
    onFlipHChange: (Boolean) -> Unit, onFlipVChange: (Boolean) -> Unit,
    onShowInfo: () -> Unit, onShowPicture: () -> Unit, onShowAudio: () -> Unit,
    onShowSubtitles: () -> Unit, onShowSpeed: () -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 86.dp)
                .fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (!moreExpanded) {
                FloatingPlayerButton("${speedLabel.removeSuffix(".0")}×", "倍速", onShowSpeed)
                FloatingPlayerButton("▱", "旋转") {
                    val next = !landscape
                    onLandscapeChange(next)
                    activity?.requestedOrientation = if (next) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                FloatingPlayerButton("›", "更多") { onMoreExpandedChange(true) }
            } else {
                TopRowItem("‹", "收起", "") { onMoreExpandedChange(false); onMoreSubChange(null) }
                when (moreSub) {
                    "定时" -> {
                        TopRowItem("‹", "返回", "") { onMoreSubChange(null) }
                        listOf(5, 10, 15, 30, 45, 60, 90).forEach { mins -> TopRowItem("◷", "${mins} 分钟后停止", "") { onTimerSet(mins) } }
                        TopRowItem("✕", "取消定时", "") { onTimerCancel() }
                    }
                    else -> {
                        TopRowItem("${speedLabel.removeSuffix(".0")}×", "速度", "") { onShowSpeed() }
                        TopRowItem("↻", "循环", if (loopEnabled) "开" else "关") {
                            val next = !loopEnabled; onLoopChange(next); player.setProperty("loop-file", if (next) "inf" else "no")
                        }
                        TopRowItem("◷", "定时", if (timerActive) "还剩 ${timerRemainingSec / 60} 分钟" else "未设置") { onMoreSubChange(if (moreSub == "定时") null else "定时") }
                        TopRowItem("A⇄B", "AB重复", if (abEnd >= 0f) "已启用" else if (abStart >= 0f) "A 点已设" else "未设置") {
                            when {
                                abEnd >= 0f -> {
                                    onAbStartChange(-1f); onAbEndChange(-1f)
                                    player.setProperty("ab-loop-a", "no"); player.setProperty("ab-loop-b", "no")
                                    onGestureHint("AB循环已取消")
                                }
                                abStart >= 0f -> {
                                    val end = position.coerceAtLeast(abStart + 0.5f); onAbEndChange(end)
                                    player.setProperty("ab-loop-a", abStart.toString()); player.setProperty("ab-loop-b", end.toString())
                                    onGestureHint("AB循环已启用")
                                }
                                else -> { onAbStartChange(position); onGestureHint("A点已设") }
                            }
                        }
                        TopRowItem("▣", "截屏", "", onTakeScreenshot)
                        TopRowItem("♪", "后台播放", if (backgroundAudio) "开" else "关") {
                            val next = !backgroundAudio; onBackgroundAudioChange(next); player.setProperty("vid", if (next) "no" else "auto")
                        }
                        TopRowItem("▱", "旋转屏幕", if (landscape) "横屏" else "竖屏") {
                            val next = !landscape; onLandscapeChange(next)
                            activity?.requestedOrientation = if (next) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        }
                        TopRowItem("⇄", "切换左右手势", if (leftHanded) "左手" else "右手") { onLeftHandedChange(!leftHanded) }
                        TopRowItem("◁▷", "左右翻转", if (flipH) "开" else "关") { onFlipHChange(!flipH) }
                        TopRowItem("△▽", "上下翻转", if (flipV) "开" else "关") { onFlipVChange(!flipV) }
                    }
                }
            }
        }
        Row(
            Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FloatingPlayerButton("ⓘ", "视频信息", onShowInfo)
            FloatingPlayerButton("◐", "画面", onShowPicture)
            FloatingPlayerButton("♫", "声音", onShowAudio)
            FloatingPlayerButton("▤", "字幕", onShowSubtitles)
        }
    }
}
