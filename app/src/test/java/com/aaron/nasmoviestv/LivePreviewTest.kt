package com.aaron.nasmoviestv

import androidx.compose.ui.geometry.Rect
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.ui.PlayRequest
import com.aaron.nasmoviestv.ui.player.PlaybackController
import com.aaron.nasmoviestv.ui.player.PlayerMode
import com.aaron.nasmoviestv.ui.player.DockedNextEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePreviewTest {
    private val channel = LiveChannel("test:1", "test", "Test channel", streamURL = "https://example.test/live")

    @Test fun fullScreenToPreviewAndBackKeepsSessionAndChannel() {
        val player = PlaybackController()
        var guideOpens = 0
        player.showGuide = { guideOpens++ }
        assertFalse(player.showLivePreview())
        player.play(PlayRequest.Live(listOf(channel), 0))
        player.currentLiveKey = channel.key
        val session = player.session
        assertTrue(player.showLivePreview())
        player.previewBounds = Rect(0f, 0f, 320f, 180f)
        assertEquals(PlayerMode.PREVIEW, player.effectiveMode)
        assertEquals(channel.key, player.currentLiveKey)
        assertSame(session, player.session)
        assertFalse(player.showLivePreview())
        assertEquals(1, guideOpens)
        assertTrue(player.expandLivePreview())
        assertEquals(PlayerMode.FULL, player.effectiveMode)
        assertSame(session, player.session)
    }

    @Test fun startingAnotherSessionClearsOldLiveSwitchAndVodDoesNotOpenGuide() {
        val player = PlaybackController()
        player.play(PlayRequest.Live(listOf(channel), 0))
        player.switchLive(listOf(channel), 0)
        player.play(PlayRequest.Url("https://example.test/movie", "Movie"))
        assertNull(player.liveSwitch)
        assertFalse(player.showLivePreview())
        assertFalse(player.expandLivePreview())
        assertEquals(PlayerMode.FULL, player.effectiveMode)
    }
    @Test fun explicitCloseStopsLiveInEveryPresentationModeWithoutReopeningPreview() {
        PlayerMode.entries.forEach { mode ->
            val player = PlaybackController()
            player.play(PlayRequest.Live(listOf(channel), 0))
            player.mode = mode
            var stops = 0
            player.explicitCloseHandler = { stops++; player.close() }
            player.requestClose()
            player.requestClose()
            assertNull(player.session)
            assertTrue(player.previewSuppressed)
            assertEquals(1, stops)
            assertEquals(1, player.explicitCloseTick)
            player.play(PlayRequest.Live(listOf(channel), 0))
            assertFalse(player.previewSuppressed)
        }
    }

    @Test fun explicitCloseRoutesDockedVodThroughSharedPlayerStop() {
        val player = PlaybackController()
        player.play(PlayRequest.Url("https://example.test/movie", "Movie"))
        player.dock()
        var stoppedDockedVod = false
        player.explicitCloseHandler = {
            stoppedDockedVod = player.docked && !player.isLive
            player.close()
        }
        player.requestClose()
        assertTrue(stoppedDockedVod)
        assertNull(player.session)
    }

    @Test fun leavingGuideCreatesADockEvenBeforeItHasMeasuredBounds() {
        val player = PlaybackController()
        player.play(PlayRequest.Live(listOf(channel), 0))
        val session = player.session
        player.showLivePreview()
        player.previewBounds = Rect(0f, 0f, 320f, 180f)
        assertEquals(PlayerMode.PREVIEW, player.effectiveMode)
        player.previewBounds = null
        assertNull(player.dockBounds)
        assertEquals(PlayerMode.DOCK, player.effectiveMode)
        assertTrue(player.docked)
        assertSame(session, player.session)
    }

    @Test fun replacementPreservesPresentationAndCannotResurrectAnOlderSession() {
        val player = PlaybackController()
        val request = PlayRequest.Url("https://example.test/current", "Current")
        val alternative = PlayRequest.Url("https://example.test/alternative", "Alternative")
        player.play(request)
        val id = player.session?.id
        player.dock()
        player.dockedMessage = "Loading"
        player.dockedNextEpisode = DockedNextEpisode("Next", 5) {}
        assertTrue(player.replace(id, alternative))
        assertEquals(PlayerMode.DOCK, player.effectiveMode)
        assertEquals(alternative, player.session?.request)
        assertNull(player.dockedMessage)
        assertNull(player.dockedNextEpisode)
        assertFalse(player.replace(id, request))
        val alternativeId = player.session?.id
        player.close()
        assertFalse(player.replace(alternativeId, request))
        assertNull(player.session)
    }

    @Test fun dockTitleUsesTheChannelSelectedAfterTheOriginalSessionStarted() {
        val player = PlaybackController()
        val newChannel = channel.copy(key = "test:2", name = "Second channel")
        player.play(PlayRequest.Live(listOf(channel), 0))
        player.currentLiveKey = newChannel.key
        player.currentLiveChannel = newChannel
        assertEquals(newChannel.name, player.title)
        player.close()
        assertNull(player.currentLiveChannel)
    }

}
