package com.example.myplayer

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

// 应用内语言设置：跟随系统 / 中文 / English，存 player_settings 的 app_language。
// 项目没有 AppCompat 依赖，不引新库：MainActivity 与 PlaybackService 在
// attachBaseContext 里用 createConfigurationContext 套上所选 Locale，
// 设置里切换后 recreate() 即时生效，重启后由 attachBaseContext 恢复。
// 资源现状：默认 values 是中文、values-en 是英文。选中文时 Locale=zh，
// 没有 values-zh 目录则回退默认（中文）；选英文走 values-en。
const val LANGUAGE_PREF_KEY = "app_language"
const val LANGUAGE_SYSTEM = "system"
const val LANGUAGE_ZH = "zh"
const val LANGUAGE_EN = "en"

fun readAppLanguage(context: Context): String =
    context.getSharedPreferences("player_settings", Context.MODE_PRIVATE)
        .getString(LANGUAGE_PREF_KEY, LANGUAGE_SYSTEM) ?: LANGUAGE_SYSTEM

fun wrapWithAppLocale(base: Context): Context {
    val language = readAppLanguage(base)
    if (language != LANGUAGE_ZH && language != LANGUAGE_EN) return base
    val locale = Locale(language)
    Locale.setDefault(locale)
    // 只覆盖 Locale，不要拷贝整份 Configuration：createConfigurationContext
    // 的 override 会在每次系统配置更新时盖回去，拷贝全字段等于把
    // orientation/screenWidthDp 等冻在 attach 那一刻（选中文/English 后
    // 横屏面板走竖屏分支就是这么来的）。空 Configuration 里未设置的字段
    // 是 undefined，updateFrom 不会覆盖系统值，方向等继续跟系统实时走，
    // 和双语前一致。fontScale 空配置默认 1.0，必须清零，否则冻结字体缩放。
    val config = Configuration()
    config.fontScale = 0f
    config.setLocale(locale)
    config.setLayoutDirection(locale)
    return base.createConfigurationContext(config)
}

// 配置变化（旋转/分屏/字体缩放）后把所选 Locale 再钉一遍：
// sparse override 正常情况下系统合并时就会保留 Locale，这里是兜底，
// 防个别 ROM 在配置更新时把 resources 的 locale 刷回系统语言。
// 只改 locale 字段，其余字段原样保留新配置。
fun reapplyAppLocale(context: Context) {
    val language = readAppLanguage(context)
    if (language != LANGUAGE_ZH && language != LANGUAGE_EN) return
    val locale = Locale(language)
    val current = context.resources.configuration
    // minSdk 23 没有 Configuration.locales（API 24），用旧字段比语言
    @Suppress("DEPRECATION")
    if (current.locale?.language == language) return
    val config = Configuration(current)
    config.setLocale(locale)
    config.setLayoutDirection(locale)
    @Suppress("DEPRECATION")
    context.resources.updateConfiguration(config, context.resources.displayMetrics)
}
