package com.example.myplayer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// 主题偏好：存在 player_settings 里，dark（深色）/ light（浅色线条）
const val THEME_PREF_KEY = "app_theme"
const val THEME_DARK = "dark"
const val THEME_LIGHT = "light"

fun readThemeMode(context: android.content.Context): String =
    context.getSharedPreferences(PreferenceFiles.PLAYER_SETTINGS, android.content.Context.MODE_PRIVATE)
        .getString(THEME_PREF_KEY, THEME_DARK) ?: THEME_DARK

// 主题色：语义色，界面底色/面板/文字/强调色/描边都走这里；
// 语义色（删除红、错误红）不走主题，保持原样。
// onVideoText 不在里面：盖在视频上的控件文字两套主题都是白色，继续用 Color.White。
data class ThemeColors(
    val isLight: Boolean,
    val bg: Color,
    val panel: Color,
    val panelSoft: Color,
    val text: Color,
    val textSecondary: Color,
    val accent: Color,
    val muted: Color,
    // 卡片描边：深色透明（不变），浅色 1dp 黑线
    val border: Color,
    val cardBg: Color,
    // 滑块未激活轨道
    val trackInactive: Color
)

// 深色（现有配色，原样保留）
val DarkThemeColors = ThemeColors(
    isLight = false,
    bg = Color(0xFF0B1016),
    panel = Color(0xFF151D26),
    panelSoft = Color(0xFF1C2732),
    text = Color.White,
    textSecondary = Color(0xFFD9E1E8),
    accent = Color(0xFF83DCCB),
    muted = Color(0xFF9AA8B5),
    border = Color.Transparent,
    cardBg = Color(0xFF151D26),
    trackInactive = Color.White.copy(alpha = .25f)
)

// 浅色线条（用户效果图：白底、黑字、细黑线框、深青绿强调色）
val LightThemeColors = ThemeColors(
    isLight = true,
    bg = Color(0xFFFFFFFF),
    panel = Color(0xFFFFFFFF),
    panelSoft = Color(0xFFF5F5F5),
    text = Color(0xFF111111),
    textSecondary = Color(0xFF666666),
    accent = Color(0xFF1B7A6E),
    muted = Color(0xFF888888),
    border = Color(0xFF111111),
    cardBg = Color(0xFFFFFFFF),
    trackInactive = Color(0xFF111111).copy(alpha = .25f)
)

val LocalThemeColors = staticCompositionLocalOf { DarkThemeColors }

object AppTheme {
    val colors: ThemeColors
        @Composable get() = LocalThemeColors.current
    val isLight: Boolean
        @Composable get() = LocalThemeColors.current.isLight
}

// 主题色别名：老代码里的 Bg/Panel/Accent/Muted/PlayerAccent/PlayerMuted 直接走主题，
// 调用处不用改名。注意这些是 @Composable getter，只能在组合里读。
val Bg: Color
    @Composable get() = AppTheme.colors.bg
val Panel: Color
    @Composable get() = AppTheme.colors.panel
val PanelSoft: Color
    @Composable get() = AppTheme.colors.panelSoft
val Accent: Color
    @Composable get() = AppTheme.colors.accent
val Muted: Color
    @Composable get() = AppTheme.colors.muted
val PlayerAccent: Color
    @Composable get() = AppTheme.colors.accent
val PlayerMuted: Color
    @Composable get() = AppTheme.colors.muted
