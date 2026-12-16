package com.example.myplayer

import android.app.Activity
import android.media.AudioManager
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import com.example.myplayer.player.MpvPlayer

/**
 * Player touch/gesture input. Keeps gesture recognition and its calculations
 * outside PlayerScreen while all playback state remains owned by the screen.
 */
@Composable
internal fun Modifier.playerGestureInput(
    uri: String,
    leftHanded: Boolean,
    density: Density,
    player: MpvPlayer,
    activity: Activity?,
    audioManager: AudioManager,
    isPlaying: Boolean,
    speedLabel: String,
    longPressSpeed: String,
    longPressBoosting: Boolean,
    brightness: Float,
    videoZoom: Float,
    videoPanX: Float,
    videoPanY: Float,
    aspectMode: Int,
    videoAspect: Float,
    videoWidth: Int,
    videoHeight: Int,
    position: Float,
    duration: Float,
    onToggleControls: () -> Unit,
    onTogglePlayback: () -> Unit,
    onLongPressBoostChanged: (Boolean) -> Unit,
    onBrightnessChanged: (Float) -> Unit,
    onVideoTransformChanged: (Float, Float, Float) -> Unit,
    onSeekPreviewChanged: (Float) -> Unit,
    onGestureHintChanged: (String) -> Unit
): Modifier {
    val latestPlaying = rememberUpdatedState(isPlaying)
    val latestSpeedLabel = rememberUpdatedState(speedLabel)
    val latestLongPressSpeed = rememberUpdatedState(longPressSpeed)
    val latestLongPressBoosting = rememberUpdatedState(longPressBoosting)
    val latestBrightness = rememberUpdatedState(brightness)
    val latestVideoZoom = rememberUpdatedState(videoZoom)
    val latestVideoPanX = rememberUpdatedState(videoPanX)
    val latestVideoPanY = rememberUpdatedState(videoPanY)
    val latestAspectMode = rememberUpdatedState(aspectMode)
    val latestVideoAspect = rememberUpdatedState(videoAspect)
    val latestVideoWidth = rememberUpdatedState(videoWidth)
    val latestVideoHeight = rememberUpdatedState(videoHeight)
    val latestPosition = rememberUpdatedState(position)
    val latestDuration = rememberUpdatedState(duration)
    val latestLeftHanded = rememberUpdatedState(leftHanded)
    val toggleControls = rememberUpdatedState(onToggleControls)
    val togglePlayback = rememberUpdatedState(onTogglePlayback)
    val setBoosting = rememberUpdatedState(onLongPressBoostChanged)
    val setBrightness = rememberUpdatedState(onBrightnessChanged)
    val setVideoTransform = rememberUpdatedState(onVideoTransformChanged)
    val setSeekPreview = rememberUpdatedState(onSeekPreviewChanged)
    val setGestureHint = rememberUpdatedState(onGestureHintChanged)

    return this
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = { toggleControls.value() },
                onDoubleTap = { togglePlayback.value() },
                onLongPress = {
                    if (latestPlaying.value && !latestLongPressBoosting.value) {
                        setBoosting.value(true)
                        player.setProperty("speed", latestLongPressSpeed.value)
                        setGestureHint.value("${latestLongPressSpeed.value.removeSuffix(".0")}× 倍速播放")
                    }
                },
                onPress = {
                    tryAwaitRelease()
                    if (latestLongPressBoosting.value) {
                        setBoosting.value(false)
                        player.setProperty("speed", latestSpeedLabel.value)
                        setGestureHint.value("")
                    }
                }
            )
        }
        .pointerInput(uri, leftHanded) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.isConsumed) return@awaitEachGesture
                val edgeMarginPx = with(density) { 48.dp.toPx() }
                if (down.position.y < edgeMarginPx || down.position.y > size.height - edgeMarginPx) return@awaitEachGesture

                var last = down.position
                var total = Offset.Zero
                var mode = 0
                var multi = false
                var previousDistance = 0f
                var previousCentroid = Offset.Zero
                var initialBrightness = latestBrightness.value
                val initialVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                var localZoom = latestVideoZoom.value
                var localPanX = latestVideoPanX.value
                var localPanY = latestVideoPanY.value
                var dragOffset = 0f

                do {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size >= 2) {
                        if (latestLongPressBoosting.value) {
                            setBoosting.value(false)
                            player.setProperty("speed", latestSpeedLabel.value)
                            setGestureHint.value("")
                        }
                        multi = true
                        mode = 3
                        val a = pressed[0].position
                        val b = pressed[1].position
                        val centroid = (a + b) / 2f
                        val distance = (a - b).getDistance().coerceAtLeast(1f)
                        if (previousDistance > 0f) {
                            val factor = distance / previousDistance
                            localZoom = (localZoom + kotlin.math.ln(factor.toDouble()).div(kotlin.math.ln(2.0)).toFloat()).coerceIn(-1f, 2f)
                            val zoomFactor = kotlin.math.exp(localZoom * kotlin.math.ln(2f))
                            val containerAspectPx = size.width.toFloat() / size.height.toFloat()
                            val baseWidthPx: Float
                            val baseHeightPx: Float
                            when (latestAspectMode.value) {
                                1 -> { baseWidthPx = size.width.toFloat(); baseHeightPx = size.height.toFloat() }
                                2 -> if (containerAspectPx > latestVideoAspect.value) {
                                    baseWidthPx = size.width.toFloat(); baseHeightPx = size.width / latestVideoAspect.value
                                } else {
                                    baseHeightPx = size.height.toFloat(); baseWidthPx = size.height * latestVideoAspect.value
                                }
                                3 -> if (latestVideoWidth.value > 0 && latestVideoHeight.value > 0) {
                                    baseWidthPx = latestVideoWidth.value.toFloat(); baseHeightPx = latestVideoHeight.value.toFloat()
                                } else if (containerAspectPx > latestVideoAspect.value) {
                                    baseHeightPx = size.height.toFloat(); baseWidthPx = size.height * latestVideoAspect.value
                                } else {
                                    baseWidthPx = size.width.toFloat(); baseHeightPx = size.width / latestVideoAspect.value
                                }
                                else -> if (containerAspectPx > latestVideoAspect.value) {
                                    baseHeightPx = size.height.toFloat(); baseWidthPx = size.height * latestVideoAspect.value
                                } else {
                                    baseWidthPx = size.width.toFloat(); baseHeightPx = size.width / latestVideoAspect.value
                                }
                            }
                            val maxPanX = ((baseWidthPx * zoomFactor - size.width) / 2f / size.width).coerceIn(0f, 2f)
                            val maxPanY = ((baseHeightPx * zoomFactor - size.height) / 2f / size.height).coerceIn(0f, 2f)
                            localPanX = (localPanX + (centroid.x - previousCentroid.x) / size.width).coerceIn(-maxPanX, maxPanX)
                            localPanY = (localPanY + (centroid.y - previousCentroid.y) / size.height).coerceIn(-maxPanY, maxPanY)
                            setVideoTransform.value(localZoom, localPanX, localPanY)
                        }
                        previousDistance = distance
                        previousCentroid = centroid
                        pressed.forEach { it.consume() }
                    } else if (pressed.size == 1 && !multi) {
                        val change = pressed[0]
                        val delta = change.position - last
                        total += delta
                        if (mode == 0 && total.getDistance() > viewConfiguration.touchSlop) {
                            if (change.isConsumed) return@awaitEachGesture
                            mode = if (kotlin.math.abs(total.x) >= kotlin.math.abs(total.y)) 1 else 2
                            if (latestLongPressBoosting.value) {
                                setBoosting.value(false)
                                player.setProperty("speed", latestSpeedLabel.value)
                                setGestureHint.value("")
                            }
                        }
                        if (mode == 1) {
                            dragOffset += delta.x / size.width * 60f
                            val preview = (latestPosition.value + dragOffset).coerceIn(0f, latestDuration.value)
                            setSeekPreview.value(preview)
                            setGestureHint.value(if (dragOffset >= 0f) "快进 ${formatGestureTime(preview)}" else "快退 ${formatGestureTime(preview)}")
                            change.consume()
                        } else if (mode == 2) {
                            val leftSide = down.position.x < size.width / 2f
                            if (leftSide xor latestLeftHanded.value) {
                                val next = (initialBrightness - total.y / size.height).coerceIn(0.02f, 1f)
                                setBrightness.value(next)
                                setGestureHint.value("☀ ${(next * 100).toInt()}%")
                            } else {
                                val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                val next = (initialVolume - total.y / size.height * maxVolume * 1.5f).toInt().coerceIn(0, maxVolume)
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                setGestureHint.value("🔊 ${(next * 100f / maxVolume.coerceAtLeast(1)).toInt()}%")
                            }
                            change.consume()
                        }
                        last = change.position
                    }
                } while (event.changes.any { it.pressed })

                if (!multi && mode == 1 && dragOffset != 0f) {
                    player.seekTo((latestPosition.value + dragOffset).coerceIn(0f, latestDuration.value).toDouble())
                    setSeekPreview.value(-1f)
                    setGestureHint.value("")
                }
                if (multi) setVideoTransform.value(localZoom, localPanX, localPanY)
            }
        }
}

private fun formatGestureTime(seconds: Float): String {
    val total = seconds.toInt().coerceAtLeast(0)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val remainder = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, remainder)
    else "%02d:%02d".format(minutes, remainder)
}
