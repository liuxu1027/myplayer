package com.example.myplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListSettingsDefaultsTest {
    @Test
    fun listAndLibraryViewDefaultsRemainCompatible() {
        assertEquals("文件", ListSettingsDefaults.CONTENT_MODE)
        assertEquals("列表", ListSettingsDefaults.LAYOUT_MODE)
        assertEquals(SORT_TITLE, ListSettingsDefaults.SORT_MODE)
    }

    @Test
    fun booleanDefaultsRemainCompatible() {
        assertTrue(ListSettingsDefaults.SHOW_LOCAL_HISTORY)
        assertTrue(ListSettingsDefaults.RESPECT_NOMEDIA)
        assertTrue(ListSettingsDefaults.SUBTITLE_AUTO_LOAD)
    }
}
