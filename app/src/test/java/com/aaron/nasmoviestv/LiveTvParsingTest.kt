package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.ChannelMapper
import com.aaron.nasmoviestv.core.livetv.ChannelNames
import com.aaron.nasmoviestv.core.livetv.EpgChannel
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.EpisodeNumber
import com.aaron.nasmoviestv.core.livetv.GuideCatalog
import com.aaron.nasmoviestv.core.livetv.GuideTime
import com.aaron.nasmoviestv.core.livetv.M3UParser
import com.aaron.nasmoviestv.core.livetv.XmlTvDate
import com.aaron.nasmoviestv.core.livetv.XmlTvParser
import com.aaron.nasmoviestv.core.livetv.XtreamAccount
import com.aaron.nasmoviestv.core.livetv.XtreamParsing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.GZIPOutputStream

class LiveTvParsingTest {
    @Test fun matchedChannelArtworkUsesSourceAndIdInPriorityOrder() {
        val icons = listOf(
            Triple("backup", "Retro.us", "https://images.example/retro.png"),
            Triple("provider", "RETRO.US", "https://provider.example/retro.png"),
            Triple("unmapped", "Retro.us", "https://other.example/not-the-same-channel.png"),
        )
        val maps = listOf(Triple("a", "backup", "retro.us"), Triple("a", "provider", "retro.us"),
            Triple("b", "backup", "missing"))
        val art = com.aaron.nasmoviestv.core.livetv.ChannelArtwork
        assertEquals(mapOf("a" to listOf("https://provider.example/retro.png", "https://images.example/retro.png")),
            art.byChannel(icons, maps, mapOf("provider" to 0, "backup" to 1)))
        assertEquals("https://provider.example/icons/retro.png", art.resolve(" /icons/retro.png ", "https://provider.example"))
        assertNull(art.resolve("file:///private/logo.png", "https://provider.example"))
    }

    private val m3u = """
        #EXTM3U url-tvg="http://epg.example.com/a.xml.gz,http://epg.example.com/b.xml" x-tvg-url="http://epg.example.com/a.xml.gz"
        #EXTINF:-1 tvg-id="bbc1.uk" tvg-name="BBC One" tvg-logo="http://logo/bbc1.png" group-title="UK" tvg-chno="101",BBC One HD
        #EXTVLCOPT:http-user-agent=MyAgent/1.0
        http://iptv.example.com/live/1.ts
        #EXTINF:-1 group-title="Sports",Sports Net 1
        http://iptv.example.com/live/2.m3u8
        #EXTINF:-1,Sports Net 1
        http://iptv.example.com/live/3.ts
    """.trimIndent()

    @Test fun m3uAttributesHeaderEpgAndKeys() {
        val pl = M3UParser.parse(m3u, "p1")
        assertEquals(listOf("http://epg.example.com/a.xml.gz", "http://epg.example.com/b.xml"), pl.epgURLs)
        assertEquals(3, pl.channels.size)
        val a = pl.channels[0]
        assertEquals("p1|bbc1.uk", a.key); assertEquals("BBC One HD", a.name); assertEquals("UK", a.group); assertEquals(101, a.number)
        assertEquals("http://logo/bbc1.png", a.logo); assertEquals("MyAgent/1.0", a.userAgent)
        assertEquals("p1|Sports Net 1", pl.channels[1].key)
        assertEquals("p1|Sports Net 1#2", pl.channels[2].key) // duplicates stay unique
    }

    @Test fun m3uPreservesQuotedCategoryNamesAndExtgrp() {
        val playlist = M3UParser.parse("""
            #EXTM3U
            #EXTINF:-1 group-title = 'News, Local' tvg-id = "local",News One
            https://example.test/live/1
            #EXTINF:-1,Sports Two
            #EXTGRP:Sports
            https://example.test/live/2
        """.trimIndent(), "test")
        assertEquals(listOf("News, Local", "Sports"), playlist.channels.map { it.group })
        assertEquals(listOf("News One", "Sports Two"), playlist.channels.map { it.name })
        assertEquals("local", playlist.channels.first().tvgID)
    }

    @Test fun channelNameNormalisationAndMapping() {
        assertEquals("cnn", ChannelNames.normalize("US: CNN HD"))
        assertEquals("BO", ChannelNames.initials("BBC One")); assertEquals("C4", ChannelNames.initials("Channel 4 News"))
        val idx = ChannelMapper.EpgIndex()
        idx.add(EpgChannel("BBC1.uk", listOf("BBC One"), null))
        idx.add(EpgChannel("cnn.us", listOf("CNN"), null))
        val ch = M3UParser.parse(m3u, "p1").channels
        assertEquals("bbc1.uk", ChannelMapper.epgID(ch[0], idx)?.lowercase())
        val cnn = ch[1].copy(name = "US: CNN HD", tvgID = null)
        assertEquals("cnn.us", ChannelMapper.epgID(cnn, idx)?.lowercase())
    }

    @Test fun xmltvDatesAndEpisodeNumbers() {
        assertEquals(Instant.parse("2026-10-10T19:30:00Z"), XmlTvDate.parse("20261010203000 +0100"))
        assertEquals(Instant.parse("2026-10-10T20:30:00Z"), XmlTvDate.parse("20261010203000"))
        val e = EpisodeNumber.parse("xmltv_ns", "2.11.0/1")
        assertEquals(3, e.season); assertEquals(12, e.episode)
        val o = EpisodeNumber.parse("onscreen", "S03E12")
        assertEquals(3, o.season); assertEquals(12, o.episode)
    }

    private val xml = """<?xml version="1.0" encoding="UTF-8"?>
        <tv>
          <channel id="bbc1.uk"><display-name>BBC One</display-name><icon src="http://logo/x.png"/></channel>
          <programme start="20261010180000 +0000" stop="20261010183000 +0000" channel="bbc1.uk">
            <title lang="en">Evening News</title><sub-title>Storm Watch</sub-title><desc>Weather.</desc>
            <category>News</category><episode-num system="xmltv_ns">2.11.</episode-num><new/>
          </programme>
          <programme start="20261010183000 +0000" channel="bbc1.uk"><title>Quiz &amp; Co</title><previously-shown/></programme>
        </tv>"""

    private fun parse(bytes: ByteArray): Pair<List<EpgChannel>, List<EpgProgramme>> {
        val chs = mutableListOf<EpgChannel>(); val ps = mutableListOf<EpgProgramme>()
        XmlTvParser({ KXmlParser() }).parse(bytes.inputStream(), { chs += it }, { ps += it })
        return chs to ps
    }

    @Test fun xmltvStreamingParse() {
        val (chs, ps) = parse(xml.toByteArray())
        assertEquals(1, chs.size); assertEquals(listOf("BBC One"), chs[0].displayNames); assertEquals("http://logo/x.png", chs[0].icon)
        assertEquals(2, ps.size)
        val p = ps[0]
        assertEquals("Evening News", p.title); assertEquals("Storm Watch", p.subtitle); assertEquals(3, p.season); assertEquals(12, p.episode)
        assertTrue(p.isNew); assertEquals(listOf("News"), p.categories)
        assertEquals("Quiz & Co", ps[1].title); assertTrue(ps[1].previouslyShown); assertNull(ps[1].stop)
    }

    @Test fun xmltvGzipIsDetected() {
        val bos = ByteArrayOutputStream(); GZIPOutputStream(bos).use { it.write(xml.toByteArray()) }
        assertEquals(2, parse(bos.toByteArray()).second.size)
    }

    @Test fun nationalAndLocalGuidePresetsAreSeparateAndRateLimited() {
        val feeds = GuideCatalog.feeds.toMap()
        val national = feeds.getValue("EPGTalk US")
        val local = feeds.getValue("EPGTalk US Local")
        assertTrue(national != local)
        for (feed in listOf(national, local)) {
            assertTrue(feed.startsWith("https://"))
            assertTrue(feed.endsWith(".xml.gz"))
            assertTrue(GuideCatalog.publicFeed(feed))
        }
    }

    @Test fun guideCellsOnlyCoverWindowAndFillGaps() {
        val from = Instant.parse("2026-10-10T18:00:00Z"); val to = Instant.parse("2026-10-10T20:00:00Z")
        val p1 = EpgProgramme("c", Instant.parse("2026-10-10T17:30:00Z"), Instant.parse("2026-10-10T18:30:00Z"), "Past+now")
        val p2 = EpgProgramme("c", Instant.parse("2026-10-10T19:00:00Z"), Instant.parse("2026-10-10T21:00:00Z"), "Later")
        val cells = GuideTime.cells(listOf(p2, p1), from, to)
        assertEquals(listOf("Past+now", null, "Later"), cells.map { it.programme?.title })
        assertEquals(from, cells[0].start)             // clipped: no past shown
        assertEquals(to, cells.last().end)
        assertEquals(Instant.parse("2026-10-10T18:00:00Z"), GuideTime.floorToHalfHour(Instant.parse("2026-10-10T18:29:59Z")))
    }

    @Test fun xtreamLenientParsingAndUrls() {
        val auth = XtreamParsing.auth("""{"user_info":{"auth":1,"status":"Active","exp_date":"1798761600","max_connections":"2","allowed_output_formats":["m3u8","ts"]}}""")
        assertEquals(2, auth.maxConnections); assertEquals(1798761600L, auth.expDate); assertTrue(auth.isActive)
        val cats = XtreamParsing.categories("""[{"category_id":"5","category_name":"Sports"},{"category_id":6,"category_name":"News"}]""")
        assertEquals(listOf("5", "6"), cats.map { it.id })
        val streams = XtreamParsing.streams("""[{"num":"7","name":"Sports Net 1","stream_type":"live","stream_id":101,"epg_channel_id":"sn1.us","category_id":"5"},
            {"num":8,"name":"A Movie","stream_type":"movie","stream_id":"102"}]""")
        val acct = XtreamAccount("line.example.com:8080/player_api.php", "user name", "p@ss")
        assertEquals("https://line.example.com:8080", acct.baseURL)
        val ch = XtreamParsing.channels(acct, "x", cats, streams, auth.allowedOutputFormats)
        assertEquals(1, ch.size)
        assertEquals("x|xt101", ch[0].key); assertEquals("Sports", ch[0].group); assertEquals(7, ch[0].number); assertEquals("sn1.us", ch[0].tvgID)
        assertEquals("https://line.example.com:8080/live/user%20name/p%40ss/101.ts", ch[0].streamURL)
        assertTrue(acct.epgURL.startsWith("https://line.example.com:8080/xmltv.php?username=user"))
    }

    @Test fun xtreamShortEpgBase64() {
        val json = """{"epg_listings":[{"title":"RXZlbmluZyBOZXdz","description":"V2VhdGhlcg==","start_timestamp":"1791655200","stop_timestamp":"1791657000"}]}"""
        val p = XtreamParsing.shortEpg(json, "c1").single()
        assertEquals("Evening News", p.title); assertEquals("Weather", p.desc); assertEquals(1791655200L, p.start.epochSecond)
    }

    @Test fun xtreamPreservesGroupsWhenProviderOmitsPrimaryCategoryName() {
        val categories = XtreamParsing.categories("""{"data":[{"category_id":"5","category_name":" Sports "}]}""")
        val streams = XtreamParsing.streams("""[
            {"stream_id":1,"category_id":"0","category_ids":[5]},
            {"stream_id":2,"category_id":"12","group_title":"Local"},
            {"stream_id":3,"category_id":"13"},
            {"stream_id":4,"category_id":"0"}
        ]""")
        val channels = XtreamParsing.channels(XtreamAccount("https://example.test", "u", "p"), "test", categories, streams)
        assertEquals(listOf("Sports", "Local", "Category 13", null), channels.map { it.group })
    }
}
