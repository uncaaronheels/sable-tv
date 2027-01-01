import XCTest
@testable import SableOne

final class SableOneTests: XCTestCase {
    func testM3UAttributesHeaderEpgAndKeys() {
        let m3u = """
        #EXTM3U url-tvg="http://epg.example.com/a.xml.gz,http://epg.example.com/b.xml" x-tvg-url="http://epg.example.com/a.xml.gz"
        #EXTINF:-1 tvg-id="bbc1.uk" tvg-name="BBC One" tvg-logo="http://logo/bbc1.png" group-title="UK" tvg-chno="101",BBC One HD
        #EXTVLCOPT:http-user-agent=MyAgent/1.0
        http://iptv.example.com/live/1.ts
        #EXTINF:-1 group-title="Sports",Sports Net 1
        http://iptv.example.com/live/2.m3u8
        #EXTINF:-1,Sports Net 1
        http://iptv.example.com/live/3.ts
        """
        let parsed = M3UParser.parse(m3u, playlistID: "p1")
        XCTAssertEqual(parsed.epgURLs, ["http://epg.example.com/a.xml.gz", "http://epg.example.com/b.xml"])
        XCTAssertEqual(parsed.channels.count, 3)
        XCTAssertEqual(parsed.channels[0].key, "p1|bbc1.uk")
        XCTAssertEqual(parsed.channels[0].name, "BBC One HD")
        XCTAssertEqual(parsed.channels[0].group, "UK")
        XCTAssertEqual(parsed.channels[0].number, 101)
        XCTAssertEqual(parsed.channels[0].userAgent, "MyAgent/1.0")
        XCTAssertEqual(parsed.channels[1].key, "p1|Sports Net 1")
        XCTAssertEqual(parsed.channels[2].key, "p1|Sports Net 1#2")
    }

    func testQuotedCategoryNames() {
        let playlist = M3UParser.parse("""
        #EXTM3U
        #EXTINF:-1 group-title = 'News, Local' tvg-id = "local",News One
        https://example.test/live/1
        #EXTINF:-1,Sports Two
        #EXTGRP:Sports
        https://example.test/live/2
        """, playlistID: "test")
        XCTAssertEqual(playlist.channels.map(\.group), ["News, Local", "Sports"])
        XCTAssertEqual(playlist.channels.map(\.name), ["News One", "Sports Two"])
    }

    func testChannelNameNormalisationAndMapping() {
        XCTAssertEqual(ChannelNames.normalize("US: CNN HD"), "cnn")
        XCTAssertEqual(ChannelNames.initials("BBC One"), "BO")
        XCTAssertEqual(ChannelNames.initials("Channel 4 News"), "C4")
        let index = EpgIndex()
        index.add(EpgChannel(id: "BBC1.uk", displayNames: ["BBC One"], icon: nil))
        index.add(EpgChannel(id: "cnn.us", displayNames: ["CNN"], icon: nil))
        let channels = M3UParser.parse("""
        #EXTM3U
        #EXTINF:-1 tvg-id="bbc1.uk",BBC One HD
        http://iptv.example.com/live/1.ts
        """, playlistID: "p1").channels
        XCTAssertEqual(ChannelMapper.epgID(channels[0], index: index)?.lowercased(), "bbc1.uk")
        var cnn = channels[0]
        cnn.name = "US: CNN HD"
        cnn.tvgID = nil
        XCTAssertEqual(ChannelMapper.epgID(cnn, index: index)?.lowercased(), "cnn.us")
    }

    func testXmltvDatesAndParse() throws {
        XCTAssertEqual(XmlTvDate.parse("20261010203000 +0100"), ISO8601DateFormatter().date(from: "2026-10-10T19:30:00Z"))
        XCTAssertEqual(XmlTvDate.parse("20261010203000"), ISO8601DateFormatter().date(from: "2026-10-10T20:30:00Z"))
        let xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tv>
          <channel id="bbc1.uk"><display-name>BBC One</display-name><icon src="http://logo/x.png"/></channel>
          <programme start="20261010180000 +0000" stop="20261010183000 +0000" channel="bbc1.uk">
            <title lang="en">Evening News</title><sub-title>Storm Watch</sub-title><desc>Weather.</desc>
            <category>News</category><episode-num system="xmltv_ns">2.11.</episode-num><new/>
          </programme>
          <programme start="20261010183000 +0000" channel="bbc1.uk"><title>Quiz &amp; Co</title><previously-shown/></programme>
        </tv>
        """
        let parser = XmlTvParser()
        try parser.parse(Data(xml.utf8))
        XCTAssertEqual(parser.channels.count, 1)
        XCTAssertEqual(parser.channels[0].displayNames, ["BBC One"])
        XCTAssertEqual(parser.programmes.count, 2)
        XCTAssertEqual(parser.programmes[0].title, "Evening News")
        XCTAssertEqual(parser.programmes[0].subtitle, "Storm Watch")
        XCTAssertEqual(parser.programmes[0].season, 3)
        XCTAssertEqual(parser.programmes[0].episode, 12)
        XCTAssertTrue(parser.programmes[0].isNew)
        XCTAssertEqual(parser.programmes[1].title, "Quiz & Co")
        XCTAssertTrue(parser.programmes[1].previouslyShown)
        XCTAssertNil(parser.programmes[1].stop)
    }

    func testGuideCells() {
        let from = ISO8601DateFormatter().date(from: "2026-10-10T18:00:00Z")!
        let to = ISO8601DateFormatter().date(from: "2026-10-10T20:00:00Z")!
        let p1 = EpgProgramme(channelID: "c", start: ISO8601DateFormatter().date(from: "2026-10-10T17:30:00Z")!, stop: ISO8601DateFormatter().date(from: "2026-10-10T18:30:00Z")!, title: "Past+now", subtitle: nil, desc: nil, categories: [], season: nil, episode: nil, episodeLabel: nil, isNew: false, previouslyShown: false, icon: nil)
        let p2 = EpgProgramme(channelID: "c", start: ISO8601DateFormatter().date(from: "2026-10-10T19:00:00Z")!, stop: ISO8601DateFormatter().date(from: "2026-10-10T21:00:00Z")!, title: "Later", subtitle: nil, desc: nil, categories: [], season: nil, episode: nil, episodeLabel: nil, isNew: false, previouslyShown: false, icon: nil)
        let cells = GuideTime.cells([p2, p1], from: from, to: to)
        XCTAssertEqual(cells.map { $0.programme?.title }, ["Past+now", nil, "Later"])
        XCTAssertEqual(cells[0].start, from)
        XCTAssertEqual(cells.last?.end, to)
    }

    func testXtreamParsing() throws {
        let auth = try XtreamParsing.auth(#"{"user_info":{"auth":1,"status":"Active","exp_date":"1798761600","max_connections":"2","allowed_output_formats":["m3u8","ts"]}}"#)
        XCTAssertEqual(auth.maxConnections, 2)
        XCTAssertEqual(auth.expDate, 1798761600)
        XCTAssertTrue(auth.isActive)
        let cats = XtreamParsing.categories(#"[{"category_id":"5","category_name":"Sports"},{"category_id":6,"category_name":"News"}]"#)
        XCTAssertEqual(cats.map(\.id), ["5", "6"])
        let streams = try XtreamParsing.streams(#"[{"num":"7","name":"Sports Net 1","stream_type":"live","stream_id":101,"epg_channel_id":"sn1.us","category_id":"5"},{"num":8,"name":"A Movie","stream_type":"movie","stream_id":"102"}]"#)
        let account = XtreamAccount(server: "line.example.com:8080/player_api.php", username: "user name", password: "p@ss", allowInsecureConnection: false)
        XCTAssertEqual(account.baseURL, "https://line.example.com:8080")
        let channels = XtreamParsing.channels(account: account, playlistID: "x", categories: cats, streams: streams, allowedFormats: auth.allowedOutputFormats)
        XCTAssertEqual(channels.count, 1)
        XCTAssertEqual(channels[0].key, "x|xt101")
        XCTAssertEqual(channels[0].group, "Sports")
        XCTAssertEqual(channels[0].hlsURL, "https://line.example.com:8080/live/user%20name/p%40ss/101.m3u8")
        XCTAssertTrue(account.epgURL.hasPrefix("https://line.example.com:8080/xmltv.php?username=user"))
    }

    func testTitleCleaner() {
        func check(_ file: String, _ title: String, _ year: Int?, _ episode: String? = nil) {
            let result = TitleCleaner.clean(file)
            XCTAssertEqual(result.title, title, file)
            XCTAssertEqual(result.year, year, file)
            XCTAssertEqual(result.episode, episode, file)
        }
        check("The.Matrix.1999.1080p.BluRay.x264-YIFY.mkv", "The Matrix", 1999)
        check("Inception.2010.720p.WEB-DL.DD5.1.H264.mp4", "Inception", 2010)
        check("Breaking.Bad.S01E02.720p.mkv", "Breaking Bad", nil, "S01E02")
        check("the_office_2x05.avi", "The Office", nil, "S02E05")
        check("1917.2019.1080p.mkv", "1917", 2019)
    }

    func testESPNDateWithoutSeconds() {
        XCTAssertEqual(ESPNDate.parse("2027-01-03T01:00Z"), ISO8601DateFormatter().date(from: "2027-01-03T01:00:00Z"))
    }

    func testFutureGameLinksToNamedChannelAndGuideListing() {
        let start = ISO8601DateFormatter().date(from: "2027-01-03T01:00:00Z")!
        let game = ScoreboardGame(
            id: "1",
            league: .nfl,
            name: "Kansas City Chiefs at Los Angeles Chargers",
            shortName: "KC @ LAC",
            status: "Scheduled",
            start: start,
            home: "Los Angeles Chargers",
            away: "Kansas City Chiefs",
            homeShort: "Chargers",
            awayShort: "Chiefs",
            homeAbbr: "LAC",
            awayAbbr: "KC",
            homeScore: "0",
            awayScore: "0",
            broadcasts: ["Peacock"],
            isLive: false,
            isFinished: false
        )
        let named = LiveChannel(key: "p|game", playlistID: "p", name: "NFL: Chiefs vs Chargers", tvgID: nil, tvgName: nil, logo: nil, group: "NFL", number: nil, streamURL: "http://example/1", hlsURL: nil, userAgent: nil, referrer: nil, sortIndex: 0)
        let listed = LiveChannel(key: "p|peacock", playlistID: "p", name: "Peacock Sports", tvgID: "peacock", tvgName: nil, logo: nil, group: "Sports", number: nil, streamURL: "http://example/2", hlsURL: nil, userAgent: nil, referrer: nil, sortIndex: 1)
        let other = LiveChannel(key: "p|espn", playlistID: "p", name: "ESPN", tvgID: "espn", tvgName: nil, logo: nil, group: "Sports", number: nil, streamURL: "http://example/3", hlsURL: nil, userAgent: nil, referrer: nil, sortIndex: 2)
        let programme = EpgProgramme(
            channelID: "peacock",
            start: start.addingTimeInterval(-15 * 60),
            stop: start.addingTimeInterval(3 * 3600),
            title: "NFL: Chiefs at Chargers",
            subtitle: nil,
            desc: nil,
            categories: ["Football"],
            season: nil,
            episode: nil,
            episodeLabel: nil,
            isNew: true,
            previouslyShown: false,
            icon: nil
        )
        let matches = SportsStore.matchingChannels(for: game, channels: [named, listed, other], programmes: [listed.key: [programme]])
        XCTAssertEqual(matches.map(\.channel.name), ["NFL: Chiefs vs Chargers", "Peacock Sports"])
        XCTAssertEqual(matches.last?.programme?.title, "NFL: Chiefs at Chargers")
        XCTAssertFalse(matches.contains { $0.channel.name == "ESPN" })
    }

    func testDemoGuideKeepsFutureShows() {
        let now = ISO8601DateFormatter().date(from: "2027-01-01T18:00:00Z")!
        let programmes = DemoGuide.programmes(now: now)
        XCTAssertTrue(programmes.contains { $0.start > now.addingTimeInterval(20 * 3600) })
        XCTAssertGreaterThan(programmes.filter { $0.channelID == "demo.bipbop" }.count, 3)
    }
}
