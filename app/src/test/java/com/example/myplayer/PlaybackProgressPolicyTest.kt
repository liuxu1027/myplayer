package com.example.myplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProgressPolicyTest {
    @Test
    fun checkpointIsNotWrittenBeforeFiveSecondInterval() {
        assertFalse(shouldPersistPlaybackProgress(nowMs = 4_999L, lastPersistMs = 0L))
    }

    @Test
    fun checkpointIsWrittenAtFiveSecondBoundary() {
        assertTrue(shouldPersistPlaybackProgress(nowMs = 5_000L, lastPersistMs = 0L))
    }

    @Test
    fun checkpointUsesElapsedTimeSincePreviousWrite() {
        assertFalse(shouldPersistPlaybackProgress(nowMs = 10_499L, lastPersistMs = 5_500L))
        assertTrue(shouldPersistPlaybackProgress(nowMs = 10_500L, lastPersistMs = 5_500L))
    }

    @Test
    fun customIntervalCanBeProvided() {
        assertFalse(shouldPersistPlaybackProgress(nowMs = 999L, lastPersistMs = 0L, intervalMs = 1_000L))
        assertTrue(shouldPersistPlaybackProgress(nowMs = 1_000L, lastPersistMs = 0L, intervalMs = 1_000L))
    }
}
