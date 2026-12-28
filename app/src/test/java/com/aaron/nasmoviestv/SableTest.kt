package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.XtreamAccount
import com.aaron.nasmoviestv.core.livetv.XtreamVodParsing
import com.aaron.nasmoviestv.core.livetv.movieURL
import com.aaron.nasmoviestv.core.realdebrid.RdTorrentInfo
import com.aaron.nasmoviestv.core.realdebrid.RdTorrentResolver
import com.aaron.nasmoviestv.core.sports.SportsEventName
import com.aaron.nasmoviestv.core.sports.SportsLeague
import com.aaron.nasmoviestv.core.sports.SportsNetworks
import com.aaron.nasmoviestv.core.sports.SportsTeam
import com.aaron.nasmoviestv.core.stremio.AddonStream
import com.aaron.nasmoviestv.core.stremio.AddonUrl
import com.aaron.nasmoviestv.core.stremio.SourceRow
import com.aaron.nasmoviestv.core.stremio.StreamInfoParser
import com.aaron.nasmoviestv.core.stremio.StremioClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class SableTest {
    // ---- Xtream login URL handling ----
    @Test fun xtreamBaseUrlNormalization() {
        assertEquals("https://line.example.com:8080", XtreamAccount(" line.example.com:8080/player_api.php ", "u", "p").baseURL)
        assertEquals("http://line.example.com", XtreamAccount("http://line.example.com/", "u", "p").baseURL)
        assertEquals("https://x.tv", XtreamAccount("https://x.tv/get.php", "u", "p").baseURL)
    }

    @Test fun xtreamCandidatesTryHttpsAndPorts() {
        val c = XtreamAccount("line.example.com", "u", "p", allowInsecureConnection = true).candidates().map { it.baseURL }
        assertEquals("https://line.example.com", c.first())
        assertTrue(c.contains("https://line.example.com"))
        assertTrue(c.any { it.endsWith(":8080") })
        val fixed = XtreamAccount("http://line.example.com:2095", "u", "p").candidates().map { it.baseURL }
        assertEquals(listOf("http://line.example.com:2095"), fixed.distinct().take(1))
    }

    @Test fun xtreamVodParsing() {
        val movies = XtreamVodParsing.movies("""[{"stream_id":"12","name":"The Matrix (1999)","stream_icon":"http://i/x.jpg","rating":"8.7","category_id":3,"container_extension":"mkv","added":"1700000000"}]""", "pl")
        assertEquals(1, movies.size)
        assertEquals("12", movies[0].streamId); assertEquals("mkv", movies[0].ext); assertEquals(1999, movies[0].cleaned.year)
        assertEquals("https://h:8080/movie/u/p/12.mkv", XtreamAccount("h:8080", "u", "p").movieURL("12", "mkv"))
        val eps = XtreamVodParsing.episodes("""{"episodes":{"1":[{"id":"501","episode_num":2,"title":"Two","container_extension":"mp4","season":1},{"id":"500","episode_num":1,"title":"One","season":1}]}}""")
        assertEquals(listOf("500", "501"), eps.map { it.id })
        assertTrue(XtreamVodParsing.movies("<html>not json</html>", "pl").isEmpty())
    }

    // ---- Stremio / sources ----
    @Test fun addonUrlParse() {
        val (base, q) = AddonUrl.parse("stremio://torrentio.strem.fun/realdebrid=KEY/manifest.json")
        assertEquals("https://torrentio.strem.fun/realdebrid=KEY", base); assertNull(q)
    }

    @Test fun cinemetaMetaParsing() {
        val o = Json.parseToJsonElement("""{"id":"tt0903747","type":"series","name":"Breaking Bad","year":"2008–2013","logo":"L","background":"B",
            "trailerStreams":[{"ytId":"abc"}],"videos":[{"id":"tt0903747:1:2","name":"Cat's in the Bag","season":1,"episode":2},{"id":"tt0903747:1:1","name":"Pilot","season":1,"episode":1},{"id":"tt0903747:0:1","name":"Special","season":0,"episode":1}]}""") as JsonObject
        val m = StremioClient.parseMeta(o)!!
        assertEquals(2008, m.year); assertTrue(m.isSeries); assertEquals(listOf("abc"), m.trailers)
        assertEquals(listOf(1, 0), m.seasons)
        assertEquals("Pilot", m.videos.first { it.season == 1 }.title)
    }

    private fun stream(name: String, title: String, hash: String = "a".repeat(40)) = AddonStream(name, title, null, null, hash, null, null, null, null)

    @Test fun sourceOrderingCachedFirstRefusedLast() {
        val rows = listOf(
            SourceRow("T", stream("Torrentio\n1080p", "Movie.2020.1080p.WEB-DL.x264\n👤 50 💾 2 GB", "b".repeat(40)), StreamInfoParser.parse("Torrentio\n1080p", "Movie.2020.1080p.WEB-DL.x264\n👤 50 💾 2 GB")),
            SourceRow("T", stream("[RD+] Torrentio\n2160p", "Movie.2020.2160p.BluRay.REMUX\n👤 10 💾 50 GB", "c".repeat(40)), StreamInfoParser.parse("[RD+] Torrentio\n2160p", "Movie.2020.2160p.BluRay.REMUX\n👤 10 💾 50 GB")),
            SourceRow("T", stream("Torrentio\n720p", "Movie.2020.720p.BluRay\n👤 5", "d".repeat(40)), StreamInfoParser.parse("Torrentio\n720p", "Movie.2020.720p.BluRay\n👤 5")),
        )
        val ordered = SourceRow.order(rows)
        assertTrue(ordered.first().looksRDCached)
        assertTrue(ordered.last().rdLikelyBlocked)
        assertEquals(50L * 1073741824, StreamInfoParser.parseSize("💾 50 GB"))
    }

    @Test fun rdChooseFile() {
        val files = listOf(RdTorrentInfo.File(1, "/Show.S01E01.mkv", 1_000), RdTorrentInfo.File(2, "/Show.S01E02.mkv", 1_100), RdTorrentInfo.File(3, "/sample.mkv", 50))
        assertEquals(2, RdTorrentResolver.chooseFile(files, null, 1, 2)?.id)
        assertEquals(1, RdTorrentResolver.chooseFile(files, 0, null, null)?.id)
        assertEquals(2, RdTorrentResolver.chooseFile(files, null, null, null)?.id)
    }

    // ---- Sports (iPhone SportsView port) ----
    @Test fun leagueClassification() {
        assertEquals(SportsLeague.NCAAF, SportsLeague.classify("USA | NCAA Football"))
        assertEquals(SportsLeague.NFL, SportsLeague.classify("NFL Sunday Ticket"))
        assertEquals(SportsLeague.NCAAB, SportsLeague.classify("College Basketball"))
        assertEquals(SportsLeague.OTHER, SportsLeague.classify("Golf"))
    }

    @Test fun eventNameParsing() {
        val (title, time) = SportsEventName.parse("NFL 709: Bills at Steelers 1:00 PM ET")
        assertEquals("Bills at Steelers", title); assertEquals("1:00 PM ET", time)
        val t = SportsEventName.teams(title)!!
        assertEquals("Bills", t.away); assertEquals("Steelers", t.home); assertEquals("at", t.separator)
        assertNull(SportsEventName.teams("ESPN SportsCenter"))
        val start = SportsEventName.startDate("11/27 8:15pm ET", Instant.parse("2026-11-27T12:00:00Z"))!!
        assertEquals(Instant.parse("2026-11-28T01:15:00Z"), start)
        assertTrue(SportsEventName.isLive(start, start.plusSeconds(3600)))
        assertFalse(SportsEventName.isLive(start, start.plusSeconds(4 * 3600)))
    }

    @Test fun sportsStartUsesTheEventsLocalDateAcrossUtcMidnight() {
        val at = Instant.parse("2026-12-09T02:00:00Z") // still December 8 in New York
        assertEquals(Instant.parse("2026-12-09T01:15:00Z"), SportsEventName.startDate("8:15 PM ET", at))
        assertEquals(Instant.parse("2026-12-10T01:15:00Z"), SportsEventName.startDate("12/9 8:15 PM ET", at))
    }

    @Test fun networksAndTeams() {
        assertEquals("ESPN2", SportsNetworks.match("US: ESPN 2 HD"))
        assertEquals("NBA TV", SportsNetworks.match("NBA TV FHD"))
        assertNull(SportsNetworks.match("HBO East"))
        val teams = listOf(SportsTeam("Buffalo Bills", "Bills", "Bills", "Buffalo", "BUF"), SportsTeam("Pittsburgh Steelers", "Steelers", "Steelers", "Pittsburgh", "PIT"))
        assertEquals("Buffalo Bills", SportsTeam.match("Bills", teams)?.displayName)
        assertEquals("Pittsburgh Steelers", SportsTeam.match("PIT", teams)?.displayName)
        val parsed = SportsTeam.parseESPN("""{"sports":[{"leagues":[{"teams":[{"team":{"displayName":"Buffalo Bills","name":"Bills","abbreviation":"BUF","logos":[{"href":"https://a/buf.png"}]}}]}]}]}""")
        assertEquals("https://a/buf.png", parsed.single().logo)
        assertNotNull(ZoneId.of("America/New_York"))
    }
}
