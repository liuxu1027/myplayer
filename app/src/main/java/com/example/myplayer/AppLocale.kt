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
    val config = Configuration(base.resources.configuration)
    config.setLocale(locale)
    config.setLayoutDirection(locale)
    return base.createConfigurationContext(config)
}
