package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.sports.FavoriteTeam
import com.aaron.nasmoviestv.core.sports.SportsLeague
import com.aaron.nasmoviestv.core.sports.SportsTeam
import com.aaron.nasmoviestv.repo.SportsRepository
import org.junit.Assert.*
import org.junit.Test
import com.aaron.nasmoviestv.ui.sports.liveFeeds
import com.aaron.nasmoviestv.ui.sports.maskScores
import java.time.Instant

class SportsHighlightsTest {
    private val now = Instant.parse("2026-12-09T01:00:00Z")
    private val channel = SportsRepository.Entry(LiveChannel("test|1", "test", "NFL Network", streamURL = "https://example.invalid/video"), SportsLeague.NFL)
    private val bills = FavoriteTeam("NFL", SportsTeam("Buffalo Bills", nickname = "Bills", abbreviation = "BUF"))
    private fun event(title: String, start: Long = 1_800L, replay: Boolean = false) =
        EpgProgramme("nfl", now.plusSeconds(start), now.plusSeconds(start + 1_800L), title, previouslyShown = replay)

    @Test fun favoriteNicknameMatchesUpcomingEvenWithoutTeamDirectory() {
        val upcoming = SportsRepository.guideGame(channel, event("Bills at Steelers"), now)!!
        assertFalse(upcoming.isLive)
        assertTrue(SportsRepository.isHighlightable(upcoming, now))
        assertTrue(SportsRepository.isFavoriteGame(upcoming, listOf(bills), emptyMap()))
        assertFalse(SportsRepository.isFavoriteGame(upcoming, listOf(bills.copy(league = "NBA")), emptyMap()))
    }

    @Test fun currentGameCountsAsLiveButReplayAndFinishedShowDoNot() {
        assertTrue(SportsRepository.guideGame(channel, event("Bills at Steelers", -60), now)!!.isLive)
        assertNull(SportsRepository.guideGame(channel, event("Bills at Steelers", -60, replay = true), now))
        assertNull(SportsRepository.guideGame(channel, event("Bills at Steelers replay", -60), now))
        assertNull(SportsRepository.guideGame(channel, event("Bills at Steelers", -1800), now))
    }

    @Test fun bruinsAgainstPanthersResolvesHockeyAndDoesNotMatchNflFavorite() {
        val generic = channel.copy(league = SportsLeague.OTHER)
        val carolina = FavoriteTeam("NFL", SportsTeam("Carolina Panthers", nickname = "Panthers"))
        val florida = FavoriteTeam("NHL", SportsTeam("Florida Panthers", nickname = "Panthers"))
        val match = SportsRepository.guideGame(generic, event("Bruins @ Panthers", -60), now)!!
        assertEquals(SportsLeague.NHL, match.league)
        assertFalse(SportsRepository.isFavoriteGame(match, listOf(carolina), emptyMap()))
        assertTrue(SportsRepository.isFavoriteGame(match, listOf(florida), emptyMap()))
    }

    @Test fun unresolvedNicknameCannotPromoteAGameForADifferentLeague() {
        val match = SportsRepository.guideGame(channel.copy(league = SportsLeague.OTHER), event("Unknown @ Panthers"), now)!!
        val carolina = FavoriteTeam("NFL", SportsTeam("Carolina Panthers", nickname = "Panthers"))
        assertFalse(SportsRepository.isFavoriteGame(match, listOf(carolina), emptyMap()))
    }

    @Test fun alternateFeedsSurviveWithFavoritesFirst() {
        val game = SportsRepository.guideGame(channel, event("Bills at Steelers", -60L), now)!!
        val alternate = channel.copy(channel = channel.channel.copy(key = "alt"))
        val missing = channel.copy(channel = channel.channel.copy(key = "empty", streamURL = ""))
        val later = channel.copy(channel = channel.channel.copy(key = "later"))
        val matches = listOf(channel to game, channel to game, alternate to game.copy(channelKey = "alt"),
            missing to game.copy(channelKey = "empty"), later to game.copy(channelKey = "later", isLive = false))
        val dashboard = SportsRepository.Dashboard(matchups = mapOf(SportsLeague.NFL to matches))
        assertEquals(listOf("alt", "test|1"), liveFeeds(dashboard, setOf("alt")).map { it.first.channel.key })
    }

    @Test fun masksCommonScoresAndLeavesResolutionAlone() {
        assertEquals("Final •• HD", maskScores("Final 103–98 HD"))
        assertEquals("4K ••", maskScores("4K 2-1"))
        assertEquals("1080p", maskScores("1080p"))
    }
}
