package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.ChannelNames
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.GuideTime
import com.aaron.nasmoviestv.core.livetv.XtreamAccount
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class GuideHorizonTest {
    private val now = Instant.parse("2026-12-10T05:30:00Z")
    private val six = now.plusSeconds(21600)
    private val twelve = now.plusSeconds(43200)
    private val tomorrow = now.plusSeconds(86400)

    @Test fun remoteCanCrossMultipleSixHourBoundaries() {
        assertEquals(six, GuideTime.adjacentWindow(now, six, now, tomorrow, true))
        assertEquals(twelve, GuideTime.adjacentWindow(six, twelve, now, tomorrow, true))
        assertEquals(now, GuideTime.adjacentWindow(six, twelve, now, tomorrow, false))
        assertNull(GuideTime.adjacentWindow(twelve, tomorrow, now, tomorrow, true))
    }

    @Test fun readWindowIncludesSixHoursBeyondEveryStartInItsBucket() {
        for (hour in 0..35) {
            val scrollTime = now.plusSeconds(hour * 3600L)
            val anchor = GuideTime.browseCacheStart(scrollTime)
            assertFalse(anchor.isAfter(scrollTime))
            assertFalse(GuideTime.browseCacheEnd(anchor).isBefore(scrollTime.plusSeconds(21600L)))
        }
    }

    @Test fun shortCoverageTriggersLookupWhileFullCoverageDoesNot() {
        val listing = EpgProgramme("hbo", now, six, "Example")
        assertFalse(GuideTime.needsProviderListings(listOf(listing), now, six, now))
        assertTrue(GuideTime.needsProviderListings(listOf(listing), six, twelve, now))
        assertFalse(GuideTime.needsProviderListings(emptyList(), tomorrow.plusSeconds(86400), tomorrow.plusSeconds(108000), now))
        assertTrue(XtreamAccount("https://example.test", "user", "password").shortEpgURL("100", 96).endsWith("&stream_id=100&limit=96"))
    }

    @Test fun usPrefixDoesNotConfuseChannelVariants() {
        assertEquals(ChannelNames.normalize("HBO West"), ChannelNames.normalize("USA HBO West*"))
        assertNotEquals(ChannelNames.normalize("USA HBO West*"), ChannelNames.normalize("USA HBO East*"))
        assertEquals("usanetwork", ChannelNames.normalize("USA Network"))
    }
}
