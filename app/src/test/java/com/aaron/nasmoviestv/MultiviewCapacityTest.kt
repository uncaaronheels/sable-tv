package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.ui.sports.multiviewCapacity
import com.aaron.nasmoviestv.ui.livetv.LivePreviewWatchdog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiviewCapacityTest {
    @Test fun providerLimitIsBoundedAndRecordingSlotsComeFirst() {
        assertEquals(2, multiviewCapacity(2, 0))
        assertEquals(1, multiviewCapacity(2, 1))
        assertEquals(0, multiviewCapacity(2, 7))
        assertEquals(2, multiviewCapacity(3, 1))
        assertEquals(3, multiviewCapacity(4, 1))
        assertEquals(4, multiviewCapacity(12, 0))
    }

    @Test fun watchdogStopsStartupAndPreviouslyAdvancingClocksThatStall() {
        val watchdog = LivePreviewWatchdog()
        watchdog.start(100L)
        assertFalse(watchdog.expired(15_099L))
        assertTrue(watchdog.expired(15_100L))
        watchdog.start(20_000L)
        watchdog.playing(21_000L)
        watchdog.timeChanged(0L, 21_000L)
        watchdog.timeChanged(500L, 21_500L)
        watchdog.timeChanged(500L, 31_500L)
        assertFalse(watchdog.expired(41_499L))
        assertTrue(watchdog.expired(41_500L))
        watchdog.timeChanged(1000L, 41_501L)
        assertFalse(watchdog.expired(41_501L))
    }

    @Test fun watchdogWaitsThroughShortBuffersAndTimesOutUnreportedClockStalls() {
        val watchdog = LivePreviewWatchdog()
        watchdog.start(0L)
        watchdog.playing(1_000L)
        // Some live inputs do not report an advancing media clock. Buffering events still detect a freeze.
        watchdog.buffering(10f, 2_000L)
        watchdog.buffering(50f, 10_000L)
        assertFalse(watchdog.expired(21_999L))
        watchdog.buffering(100f, 21_999L)
        assertFalse(watchdog.expired(40_000L))
        watchdog.buffering(0f, 50_000L)
        assertTrue(watchdog.expired(70_000L))
    }
}
