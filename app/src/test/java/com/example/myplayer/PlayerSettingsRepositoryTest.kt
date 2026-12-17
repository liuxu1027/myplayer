package com.example.myplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerSettingsRepositoryTest {
    @Test
    fun invalidThemeFallsBackToDark() {
        assertEquals(THEME_DARK, normalizeThemeMode(null))
        assertEquals(THEME_DARK, normalizeThemeMode("unknown"))
        assertEquals(THEME_LIGHT, normalizeThemeMode(THEME_LIGHT))
    }

    @Test
    fun playbackSpeedUsesDefaultsAndClampsToSupportedRange() {
        assertEquals(1f, normalizePlaybackSpeed(null), 0.001f)
        assertEquals(1f, normalizePlaybackSpeed("not-a-number"), 0.001f)
        assertEquals(0.5f, normalizePlaybackSpeed("0.1"), 0.001f)
        assertEquals(3f, normalizePlaybackSpeed("9"), 0.001f)
    }

    @Test
    fun longPressSpeedUsesDefaultsAndClampsToSupportedRange() {
        assertEquals(2f, normalizeLongPressSpeed(null), 0.001f)
        assertEquals(2f, normalizeLongPressSpeed("invalid"), 0.001f)
        assertEquals(1.5f, normalizeLongPressSpeed("1"), 0.001f)
        assertEquals(8f, normalizeLongPressSpeed("20"), 0.001f)
    }

    @Test
    fun speedFormattingIsLocaleIndependentAndStable() {
        assertEquals("1.25", formatPlaybackSpeed(1.25f))
        assertEquals("2.0", formatLongPressSpeed(2f))
        assertEquals("3", formatPlaybackSpeed(4f))
    }
}
