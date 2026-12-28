package com.aaron.nasmoviestv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProgressTest {
    @Test fun startupClockCannotReplaceSavedResumeBeforeSeek() {
        val progress = PlaybackProgress(startAtMs = 1_200_000L, startedAtMs = 0L)

        progress.observe(0L, 500L)
        progress.observe(500L, 1_000L)
        assertNull(progress.confirmedPositionMs)
        assertEquals(PlaybackProgress.Timeout.STARTUP, progress.timeout(12_000L))

        progress.observe(1_200_000L, 1_500L)
        assertNull(progress.confirmedPositionMs)
        progress.observe(1_200_500L, 2_000L)
        assertEquals(1_200_500L, progress.confirmedPositionMs)
    }

    @Test fun stalledClockKeepsCheckpointAndTriggersRecovery() {
        val progress = PlaybackProgress(startAtMs = 0L, startedAtMs = 0L)
        progress.observe(1_000L, 1_000L)
        progress.observe(2_000L, 2_000L)
        progress.observe(2_000L, 20_000L)
        progress.observe(0L, 20_500L)
        progress.observe(500L, 21_000L)

        assertNull(progress.timeout(21_999L))
        assertEquals(PlaybackProgress.Timeout.STALLED, progress.timeout(22_000L))
        assertFalse(progress.waitingForPlayback(6_999L))
        assertTrue(progress.waitingForPlayback(7_000L))
        assertEquals(2_000L, progress.confirmedPositionMs)
    }

    @Test fun pauseOrSeekDefersTimeoutAndAdvancingAfterRewindUpdatesCheckpoint() {
        val progress = PlaybackProgress(startAtMs = 0L, startedAtMs = 0L)
        progress.observe(29_000L, 29_000L)
        progress.observe(30_000L, 30_000L)
        progress.deferTimeout(80_000L)
        progress.seek(80_500L)
        progress.observe(4_000L, 81_000L)

        assertNull(progress.timeout(90_000L))
        assertEquals(30_000L, progress.confirmedPositionMs)
        progress.observe(5_000L, 82_000L)
        assertEquals(5_000L, progress.confirmedPositionMs)
    }

    @Test fun completionRequiresPlaybackNearTheReportedEnd() {
        val progress = PlaybackProgress(startAtMs = 0L, startedAtMs = 0L)
        assertFalse(progress.reachedEnd(60_000L))
        progress.observe(19_000L, 1_000L)
        progress.observe(20_000L, 2_000L)
        assertFalse(progress.reachedEnd(60_000L))
        progress.observe(58_000L, 3_000L)
        assertTrue(progress.reachedEnd(60_000L))
        progress.markCompleted(60_000L)
        assertEquals(60_000L, progress.confirmedPositionMs)
    }
    @Test fun liveClockDiscontinuityCanResumeAdvancing() {
        val progress = PlaybackProgress(0, 0, allowClockReset = true)
        progress.observe(10_000, 1_000)
        progress.observe(11_000, 2_000)
        progress.observe(0, 3_000)
        progress.observe(1_000, 4_000)
        assertEquals(1_000L, progress.confirmedPositionMs)
        assertNull(progress.timeout(23_999))
    }

}
