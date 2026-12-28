package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.sports.FavoriteTeam
import com.aaron.nasmoviestv.core.sports.SportsLeague
import com.aaron.nasmoviestv.core.sports.SportsLocalStations
import com.aaron.nasmoviestv.core.sports.SportsTeam
import com.aaron.nasmoviestv.repo.SportsRepository
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class SportsLocalStationsTest {
    private val favorite = FavoriteTeam("NFL", SportsTeam("Carolina Panthers", "Panthers", "Panthers", "Carolina", "CAR"))
    private val now = Instant.parse("2026-12-12T06:00:00Z")
    private fun channel(name: String, group: String = "USA | News", epgId: String? = null) =
        LiveChannel(name, "p", name, tvgID = epgId, group = group, streamURL = "https://example.test/live")
    private val local = SportsRepository.Entry(channel("FOX 46 Charlotte (WJZY)"), SportsLeague.OTHER, true)

    @Test fun discoversCharlotteAffiliatesOutsideSportsGroups() {
        val lookup = SportsLocalStations.Lookup(listOf(favorite))
        assertTrue(lookup.matches(local.channel))
        assertTrue(lookup.matches(channel("CBS 3", epgId = "WBTV.us")))
        assertTrue(lookup.matches(channel("Charlotte NC | NBC 36")))
        assertFalse(lookup.matches(channel("CBS 46 Atlanta")))
        assertFalse(lookup.matches(channel("FOX WJZY", "USA 24/7")))
        val florida = SportsLocalStations.Lookup(listOf(FavoriteTeam("NHL", SportsTeam("Florida Panthers", location = "Florida"))))
        assertFalse(florida.matches(local.channel))
    }

    @Test fun findsUpcomingGameButRejectsPreviewsAndReplays() {
        val listing = EpgProgramme("WJZY", now.plusSeconds(86_400L * 4), title = "NFL Football",
            subtitle = "New Orleans Saints at Carolina Panthers")
        val game = SportsRepository.guideGame(local, listing, now)
        assertNotNull(game)
        assertEquals(SportsLeague.NFL, game!!.league)
        assertFalse(game.isLive)
        assertTrue(SportsRepository.isFavoriteGame(game, listOf(favorite), emptyMap()))
        assertEquals(game.start, listing.start)
        assertNull(SportsRepository.guideGame(local, listing.copy(title = "Saints at Panthers Pregame"), now))
        assertNull(SportsRepository.guideGame(local, listing.copy(title = "Local News"), now))
        assertNull(SportsRepository.guideGame(local, listing.copy(previouslyShown = true), now))
    }

    @Test fun mayReadTwoExplicitTeamNamesFromGameDescription() {
        val listing = EpgProgramme("WJZY", now.plusSeconds(3600), title = "NFL Football",
            desc = "The New Orleans Saints visit the Carolina Panthers in a divisional game.")
        val game = SportsRepository.guideGame(local, listing, now)
        assertNotNull(game)
        assertEquals("New Orleans Saints", game!!.away)
        assertEquals("Carolina Panthers", game.home)
    }
    @Test fun scanFindsOneEarliestFutureBroadcastAndPrefersLocalOnTies() {
        val espn = SportsRepository.Entry(channel("ESPN", "USA Sports"), SportsLeague.NFL)
        val game = EpgProgramme("test", now.plusSeconds(86400), title = "NFL Football",
            subtitle = "New Orleans Saints at Carolina Panthers")
        val listing = mapOf(
            espn.channel.key to listOf(game, game.copy(start = now)),
            local.channel.key to listOf(game.copy(start = now.plusSeconds(7200), previouslyShown = true), game),
        )
        val earliest = SportsRepository.earliestBroadcast(listOf(espn, local), listing, favorite, now)
        assertEquals(game.start, earliest?.programme?.start)
        assertEquals(local.channel.key, earliest?.entry?.channel?.key)
    }
}
