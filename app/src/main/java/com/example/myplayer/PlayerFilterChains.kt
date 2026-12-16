package com.example.myplayer

import java.util.Locale

/** Values used to construct mpv's video filter chain. Kept independent of Compose state. */
internal data class VideoFilterSettings(
    val cropLeft: Float = 0f,
    val cropRight: Float = 0f,
    val cropTop: Float = 0f,
    val cropBottom: Float = 0f,
    val hqdn3dOn: Boolean = false,
    val hqdn3dSpatial: Float = 4f,
    val hqdn3dTemporal: Float = 6f,
    val gradfunOn: Boolean = false,
    val gradfunStrength: Float = 1.2f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val sharpness: Float = 0f
)

/** Values used to construct mpv's audio filter chain. */
internal data class AudioFilterSettings(
    val dynaudnormOn: Boolean = false,
    val extrastereoOn: Boolean = false,
    val earwaxOn: Boolean = false,
    val bassGain: Float = 0f,
    val trebleGain: Float = 0f
)

/** Builds the complete video filter chain without touching player or UI state. */
internal fun buildVideoFilterChain(
    settings: VideoFilterSettings,
    videoWidth: Double,
    videoHeight: Double
): String {
    val parts = mutableListOf<String>()
    if (videoWidth > 0.0 && videoHeight > 0.0 &&
        (settings.cropLeft > 0f || settings.cropRight > 0f ||
            settings.cropTop > 0f || settings.cropBottom > 0f)
    ) {
        val width = (videoWidth * (100f - settings.cropLeft - settings.cropRight) / 100f).toInt()
        val height = (videoHeight * (100f - settings.cropTop - settings.cropBottom) / 100f).toInt()
        val left = (videoWidth * settings.cropLeft / 100f).toInt()
        val top = (videoHeight * settings.cropTop / 100f).toInt()
        if (width > 0 && height > 0) parts += "crop=$width:$height:$left:$top"
    }
    if (settings.hqdn3dOn) {
        parts += "hqdn3d=${String.format(Locale.US, "%.1f", settings.hqdn3dSpatial)}:${String.format(Locale.US, "%.1f", settings.hqdn3dSpatial * 0.75f)}:${String.format(Locale.US, "%.1f", settings.hqdn3dTemporal)}:${String.format(Locale.US, "%.1f", settings.hqdn3dTemporal * 0.75f)}"
    }
    if (settings.gradfunOn) parts += "gradfun=${String.format(Locale.US, "%.2f", settings.gradfunStrength)}:16"
    if (settings.flipH) parts += "hflip"
    if (settings.flipV) parts += "vflip"
    if (settings.sharpness > 0f) parts += "unsharp=5:5:${String.format(Locale.US, "%.2f", settings.sharpness)}"
    return parts.joinToString(",")
}

/** Builds the complete audio filter chain without touching player or UI state. */
internal fun buildAudioFilterChain(settings: AudioFilterSettings): String {
    val parts = mutableListOf<String>()
    if (settings.dynaudnormOn) parts += "dynaudnorm"
    if (settings.extrastereoOn) parts += "extrastereo"
    if (settings.earwaxOn) parts += "earwax"
    if (settings.bassGain != 0f) {
        parts += "equalizer=f=100:width_type=o:width=2:g=${String.format(Locale.US, "%.1f", settings.bassGain)}"
    }
    if (settings.trebleGain != 0f) {
        parts += "equalizer=f=10000:width_type=o:width=2:g=${String.format(Locale.US, "%.1f", settings.trebleGain)}"
    }
    return parts.joinToString(",")
}
