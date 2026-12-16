package com.example.myplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaLibraryLogicTest {
    private fun media(
        name: String,
        mime: String = "video/mp4",
        duration: Long = 0L,
        modified: Long = 0L
    ) = LibraryMedia(
        uri = "content://media/$name",
        name = name,
        folder = "Movies",
        mime = mime,
        duration = duration,
        modified = modified
    )

    @Test
    fun classifiesNonVideoAsOther() {
        assertEquals("其他", classifyMedia(media("track.mp3", mime = "audio/mpeg", duration = 5_000_000L)))
    }

    @Test
    fun classifiesEpisodesByFilenameBeforeDuration() {
        assertEquals("电视剧", classifyMedia(media("Show.S02E03.mkv", duration = 7_200_000L)))
        assertEquals("电视剧", classifyMedia(media("某剧 第12集.mp4", duration = 5_000_000L)))
    }

    @Test
    fun classifiesVideoAtExistingSeventyMinuteBoundary() {
        assertEquals("电视剧", classifyMedia(media("short.mp4", duration = 4_199_999L)))
        assertEquals("电影", classifyMedia(media("feature.mp4", duration = 4_200_000L)))
    }

    @Test
    fun defaultSortDirectionKeepsExistingBehavior() {
        assertEquals(true, defaultSortAscending(SORT_TITLE))
        assertEquals(false, defaultSortAscending(SORT_DATE))
        assertEquals(false, defaultSortAscending(SORT_LENGTH))
    }

    @Test
    fun sortsByTitleDateAndDurationInBothDirections() {
        val values = listOf(
            media("Beta", duration = 30L, modified = 200L),
            media("alpha", duration = 10L, modified = 300L),
            media("Gamma", duration = 20L, modified = 100L)
        )

        assertEquals(listOf("alpha", "Beta", "Gamma"), sortMediaItems(values, SORT_TITLE, true).map { it.name })
        assertEquals(listOf("Gamma", "Beta", "alpha"), sortMediaItems(values, SORT_TITLE, false).map { it.name })
        assertEquals(listOf("Gamma", "Beta", "alpha"), sortMediaItems(values, SORT_DATE, true).map { it.name })
        assertEquals(listOf("alpha", "Beta", "Gamma"), sortMediaItems(values, SORT_DATE, false).map { it.name })
        assertEquals(listOf("alpha", "Gamma", "Beta"), sortMediaItems(values, SORT_LENGTH, true).map { it.name })
        assertEquals(listOf("Beta", "Gamma", "alpha"), sortMediaItems(values, SORT_LENGTH, false).map { it.name })
    }
}
