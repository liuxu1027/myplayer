package com.example.myplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class PreferenceKeysTest {
    @Test
    fun persistedPreferenceFileNamesRemainStable() {
        assertEquals("player_settings", PreferenceFiles.PLAYER_SETTINGS)
        assertEquals("media_library", PreferenceFiles.MEDIA_LIBRARY)
        assertEquals("private_space", PreferenceFiles.PRIVATE_SPACE)
        assertEquals("list_settings", PreferenceFiles.LIST_SETTINGS)
        assertEquals("recent_playback", PreferenceFiles.RECENT_PLAYBACK)
        assertEquals("media_spaces", PreferenceFiles.MEDIA_SPACES)
        assertEquals("media_space_assignments", PreferenceFiles.MEDIA_SPACE_ASSIGNMENTS)
        assertEquals("network_history", PreferenceFiles.NETWORK_HISTORY)
        assertEquals("subtitle_folders", PreferenceFiles.SUBTITLE_FOLDERS)
    }

    @Test
    fun persistedPreferenceKeysRemainStable() {
        assertEquals("items", PreferenceKeys.ITEMS)
        assertEquals("uri", PreferenceKeys.URI)
        assertEquals("position", PreferenceKeys.POSITION)
        assertEquals("duration", PreferenceKeys.DURATION)
        assertEquals("long-press-speed", PreferenceKeys.LONG_PRESS_SPEED)
        assertEquals("excluded_folders", PreferenceKeys.EXCLUDED_FOLDERS)
        assertEquals("sub-scale", PreferenceKeys.SUB_SCALE)
        assertEquals("hwdec", PreferenceKeys.HWDEC)
    }

    @Test
    fun categoryScrollKeysKeepTheirExistingFormat() {
        assertEquals("cat_scroll_index_电影", PreferenceKeys.categoryScrollIndex("电影"))
        assertEquals("cat_scroll_offset_电视剧", PreferenceKeys.categoryScrollOffset("电视剧"))
    }
}
