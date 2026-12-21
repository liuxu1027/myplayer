package com.example.myplayer

import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 从 MainActivity.kt 拆出：首页海报、缩略图、NEW 角标（MainActivity 接近推送字节上限）。
// 同包顶层函数，调用处不用改；颜色走 AppTheme，浅色下海报仍是深色装饰渐变、字保持白色。

@Composable
fun PosterItem(label: String, title: String, variant: Int, count: Int, thumbUri: String? = null, onClick: () -> Unit) {
    Column(Modifier.width(142.dp).clickable { onClick() }) {
        if (thumbUri != null) {
            // Round-2：海报封面轮番/随机切换内容缩略图
            VideoThumbnail(uri = thumbUri, isVideo = true, modifier = Modifier.fillMaxWidth().height(178.dp).clip(RoundedCornerShape(16.dp)))
        } else {
            PosterArt(label, Modifier.fillMaxWidth().height(178.dp), variant)
        }
        Spacer(Modifier.height(8.dp))
        Text(title, color = AppTheme.colors.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text(stringResource(R.string.main_poster_film_count, count), color = Muted, fontSize = 11.sp)
    }
}

@Composable
fun PosterArt(label: String, modifier: Modifier, variant: Int) {
    val palettes = listOf(
        listOf(Color(0xFF456B70), Color(0xFF172D3A), Color(0xFF101820)),
        listOf(Color(0xFF8A7058), Color(0xFF3A3540), Color(0xFF171B24)),
        listOf(Color(0xFF526B80), Color(0xFF26384B), Color(0xFF111923))
    )
    Box(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(palettes[variant % palettes.size])),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(.48f).align(Alignment.BottomCenter)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .42f)))))
        Text(label, color = Color.White.copy(alpha = .88f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
    }
}

// Round-2：视频缩略图（系统 MediaStore 缩略图缓存）；音频显示音符占位。
// 已知限制（S-08）：缩略图需要 Android 10+——loadThumbnail 是 API 29 接口，
// Android 6–9 只显示图标占位，已在 README 与帮助文档「兼容性说明」注明。
@Composable
fun VideoThumbnail(uri: String, isVideo: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                if (isVideo && android.os.Build.VERSION.SDK_INT >= 29) {
                    context.contentResolver.loadThumbnail(android.net.Uri.parse(uri), android.util.Size(480, 270), null).asImageBitmap()
                } else null
            }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap!!, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(Panel).border(1.dp, AppTheme.colors.border, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (isVideo) Icons.Outlined.PlayCircle else Icons.Outlined.MusicNote,
                contentDescription = null,
                tint = Muted,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
fun NewBadge() {
    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Accent).padding(horizontal = 4.dp, vertical = 1.dp)) {
        Text("NEW", color = Bg, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}
