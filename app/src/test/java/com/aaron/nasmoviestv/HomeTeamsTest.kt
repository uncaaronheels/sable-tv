package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.*
import com.aaron.nasmoviestv.core.sports.*
import com.aaron.nasmoviestv.repo.*
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.*

class HomeTeamsTest {
    private val now = Instant.parse("2026-10-11T17:00:00Z")
    private val panthers = HomeTeams.favorites.first()
    private fun listing(title: String, league: SportsLeague = SportsLeague.NFL): SportsGame? {
        val ch = LiveChannel("id", "p", "Sports", streamURL = "https://example.invalid/live")
        val entry = SportsRepository.Entry(ch, league)
        return SportsRepository.guideGame(entry, EpgProgramme("epg", now, now.plusSeconds(10800), title), now)
    }
    private fun matches(title: String, team: FavoriteTeam = panthers, league: SportsLeague = SportsLeague.NFL) =
        listing(title, league)?.let { SportsRepository.isFavoriteGame(it, listOf(team), emptyMap()) } == true

    @Test fun noHockeyInPanthersDvr() {
        for (bad in listOf("Florida Panthers vs Bruins", "Bruins @ Panthers", "NHL: Panthers vs Hurricanes",
            "Panthers at Unknown", "Pittsburgh Panthers at Duke", "Panthers at Jets", "Panthers at Saints replay",
            "Carolina Panthers vs Steelers highlights")) assertFalse(bad, matches(bad))
        assertTrue(matches("Panthers at Saints"))
        assertTrue(matches("Carolina Panthers at Steelers", league = SportsLeague.OTHER))
        assertFalse(matches("Carolina Panthers at Steelers", league = SportsLeague.NHL))
        assertTrue(matches("Florida Panthers at Carolina Hurricanes", HomeTeams.favorites[2], SportsLeague.NHL))
    }

    @Test fun collegesNeedTheCorrectSportAndSchool() {
        val unc = HomeTeams.favorites[5]
        val app = HomeTeams.favorites[6]
        assertTrue(matches("UNC vs Duke", unc, SportsLeague.NCAAB))
        assertFalse(matches("North Carolina State vs Duke", unc, SportsLeague.NCAAB))
        assertFalse(matches("UNC vs Duke", unc, SportsLeague.NCAAF))
        assertFalse(matches("Women's College Basketball: UNC vs Duke", unc, SportsLeague.NCAAB))
        assertTrue(matches("Appalachian State at Marshall", app, SportsLeague.NCAAF))
        assertFalse(matches("West Virginia Mountaineers vs Marshall", app, SportsLeague.NCAAF))
        assertFalse(matches("Mountaineers vs Marshall", app, SportsLeague.NCAAF))
    }

    @Test fun twoFavoritesOneBookingAndLeagueSpecificKeys() {
        assertEquals(7, HomeTeams.favorites.map { it.recordKey }.distinct().size)
        val g = listing("Carolina Panthers at Pittsburgh Steelers")!!
        assertTrue(HomeTeams.favorites.take(2).all { SportsRepository.isFavoriteGame(g, listOf(it), emptyMap()) })
        assertEquals(gameKey(g, emptyMap()), gameKey(listing("Steelers vs Panthers")!!, emptyMap()))
        assertNotEquals(gameKey(g, emptyMap()), gameKey(g.copy(league = SportsLeague.NHL), emptyMap()))
        assertTrue(SportsSettings().autoTeams.isEmpty())
    }

    @Test fun rejectsWrongTeamProfile() {
        val profile = Json.parseToJsonElement("""{"team":{"id":"26","displayName":"Florida Panthers"}}""").jsonObject
        assertTrue(runCatching { pulse(HomeTeams.clubs.first(), profile, JsonObject(emptyMap())) }.isFailure)
    }
}
