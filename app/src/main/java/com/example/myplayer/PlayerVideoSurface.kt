package com.example.myplayer

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.myplayer.player.MpvPlayer

/**
 * Owns only the Android SurfaceView bridge for mpv.
 *
 * Keep the Surface lifecycle deliberately unchanged: bind on surfaceCreated,
 * never rebind on surfaceChanged, and release on surfaceDestroyed. In
 * particular, a size-only change must not recreate mpv's GPU video output.
 */
@Composable
internal fun PlayerVideoSurface(
    uri: String,
    player: MpvPlayer,
    modifier: Modifier,
    bufferWidthPx: Int,
    bufferHeightPx: Int,
    onSurfaceReadyChanged: (Boolean) -> Unit
) {
    androidx.compose.runtime.key(uri) {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                SurfaceView(context).also { surfaceView ->
                    surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            onSurfaceReadyChanged(true)
                            if (holder.surface.isValid) {
                                player.setSurface(holder.surface)
                            }
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int
                        ) {
                            // Do not call setSurface here. A size-only change does not
                            // replace the Surface and rebinding recreates mpv's GPU VO.
                            if (width <= 0 || height <= 0 || !holder.surface.isValid) return
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            onSurfaceReadyChanged(false)
                            player.setSurface(null)
                        }
                    })
                }
            },
            update = { surfaceView ->
                // Keep the buffer at the baseline frame size; pinch zoom changes
                // the View bounds, not the underlying Surface buffer.
                val frame = surfaceView.holder.surfaceFrame
                if (frame.width() != bufferWidthPx || frame.height() != bufferHeightPx) {
                    surfaceView.holder.setFixedSize(bufferWidthPx, bufferHeightPx)
                }
            }
        )
    }
}
