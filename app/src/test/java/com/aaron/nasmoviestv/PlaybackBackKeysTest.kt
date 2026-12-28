package com.aaron.nasmoviestv

import android.view.KeyEvent
import com.aaron.nasmoviestv.ui.player.PlaybackBackKeys
import org.junit.Assert.*
import org.junit.Test

class PlaybackBackKeysTest {
    private val key = PlaybackBackKeys.Key(1, KeyEvent.KEYCODE_BACK, 100L)

    @Test fun holdStopsOnceAndOwnsReleaseAfterPlaybackCloses() {
        val keys = PlaybackBackKeys()
        var stops = 0
        var backs = 0
        val stop: () -> Unit = { stops++ }
        assertTrue(keys.down(key, 0, stop))
        keys.hold(key, stop)
        assertTrue(keys.down(key, 2, null))
        keys.hold(key, null)
        assertTrue(keys.up(key, false, true, null) { backs++ })
        assertEquals(1, stops)
        assertEquals(0, backs)
    }

    @Test fun shortEscapeAndHoldWithoutRepeatAreDistinctActions() {
        val keys = PlaybackBackKeys()
        val escape = key.copy(code = KeyEvent.KEYCODE_ESCAPE)
        var stops = 0
        var backs = 0
        val stop: () -> Unit = { stops++ }
        assertTrue(keys.down(escape, 0, stop))
        assertTrue(keys.up(escape, false, false, stop) { backs++ })
        assertTrue(keys.down(key, 0, stop))
        assertTrue(keys.up(key, false, true, stop) { backs++ })
        assertEquals(1, stops)
        assertEquals(1, backs)
    }

    @Test fun canceledOrReplacedOwnerCannotAffectCurrentPlayer() {
        val keys = PlaybackBackKeys()
        var actions = 0
        val stop: () -> Unit = { actions++ }
        val replacement: () -> Unit = { actions += 10 }
        assertFalse(keys.down(key, 0, null))
        assertTrue(keys.down(key, 0, stop))
        assertFalse(keys.up(key.copy(deviceId = 2), false, false, stop) { actions++ })
        assertTrue(keys.up(key, true, true, stop) { actions++ })
        assertTrue(keys.down(key, 0, stop))
        keys.hold(key, replacement)
        assertTrue(keys.up(key, false, false, replacement) { actions++ })
        assertEquals(0, actions)
    }
}
