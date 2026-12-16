package com.example.myplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Isolated loading, buffering, initialization and end-of-playback presentation. */
@Composable
internal fun BoxScope.PlayerStatusOverlay(
    initState: Int,
    eofNotice: Boolean,
    loadFailed: Boolean,
    duration: Float,
    ready: Boolean,
    buffering: Boolean,
    bufferingPercent: Int,
    lastError: String
) {
                if (initState == 2) {
                    Text("libmpv 初始化失败，请检查运行日志", color = Color.White,
                        modifier = Modifier.align(Alignment.Center).padding(12.dp))
                } else if (initState == 0) {
                    Text("初始化中…", color = Color.White,
                        modifier = Modifier.align(Alignment.Center).padding(12.dp))
                }

                if (eofNotice) {
                    Text("播放已结束", color = Color.White,
                        modifier = Modifier.align(Alignment.Center).padding(12.dp))
                }

                // 加载/缓冲/失败提示：不再黑屏干等
                if (loadFailed && duration <= 0f) {
                    Column(
                        Modifier.align(Alignment.Center)
                            .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 22.dp, vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("加载失败", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        val error = lastError
                        if (error.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(error, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("检查网络或代理设置，点 ⓘ 可看调试日志", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                    }
                } else if (ready && duration <= 0f) {
                    Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = Color.White)
                        Spacer(Modifier.height(10.dp))
                        Text("正在加载…", color = Color.White, fontSize = 14.sp)
                    }
                } else if (buffering) {
                    Column(
                        Modifier.align(Alignment.Center)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = Color.White)
                        Spacer(Modifier.height(8.dp))
                        Text("缓冲中 $bufferingPercent%", color = Color.White, fontSize = 13.sp)
                    }
                }
}
