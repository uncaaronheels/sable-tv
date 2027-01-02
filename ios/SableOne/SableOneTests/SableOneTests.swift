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

    func testGuideLayoutPlacesNowInsideTheOpeningHalfHour() {
        let now = ISO8601DateFormatter().date(from: "2026-10-10T18:10:00Z")!
        let start = GuideLayout.windowStart(now: now)
        XCTAssertEqual(start, ISO8601DateFormatter().date(from: "2026-10-10T18:00:00Z"))
        XCTAssertEqual(GuideLayout.x(now, windowStart: start), 10 * GuideLayout.pointsPerMinute, accuracy: 0.1)
        XCTAssertEqual(GuideLayout.width(from: start, to: start.addingTimeInterval(1800)), 30 * GuideLayout.pointsPerMinute, accuracy: 0.1)
    }

    func testShieldMatchPrefersTheSameChannelAndTime() {
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        let rows = [
            ShieldSearchRow(id: "cbs", channel: "CBS", title: "NFL Football", detail: nil, start: start, end: start.addingTimeInterval(3600), replay: false),
            ShieldSearchRow(id: "espn", channel: "ESPN", title: "NFL Football", detail: nil, start: start, end: start.addingTimeInterval(3600), replay: false),
        ]
        let programme = EpgProgramme(channelID: "espn", start: start, stop: start.addingTimeInterval(3600), title: "NFL Football", subtitle: nil, desc: nil, categories: [], season: nil, episode: nil, episodeLabel: nil, isNew: false, previouslyShown: false, icon: nil)
        let choice = ShieldListingMatch.choose(rows: rows, channel: "ESPN HD", programme: programme, now: start)
        XCTAssertEqual(choice.primary?.id, "espn")
    }

    func testShieldMatchIgnoresADifferentShow() {
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        let rows = [
            ShieldSearchRow(id: "other", channel: "ESPN", title: "SportsCenter", detail: nil, start: start, end: start.addingTimeInterval(1800), replay: false),
        ]
        let programme = EpgProgramme(channelID: "espn", start: start, stop: start.addingTimeInterval(3600), title: "NFL Football", subtitle: nil, desc: nil, categories: [], season: nil, episode: nil, episodeLabel: nil, isNew: false, previouslyShown: false, icon: nil)
        let choice = ShieldListingMatch.choose(rows: rows, channel: "ESPN", programme: programme, now: start)
        XCTAssertNil(choice.primary)
        XCTAssertTrue(choice.alternatives.isEmpty)
    }

    func testSportsBroadcastPrefersTheLocalStation() {
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        let game = ScoreboardGame(
            id: "g1", league: .nfl, name: "Buffalo Bills at Miami Dolphins", shortName: "BUF @ MIA",
            status: "Sun 1:00 PM", start: start, home: "Miami Dolphins", away: "Buffalo Bills",
            homeScore: "", awayScore: "", isLive: false,
            homeNick: "Dolphins", awayNick: "Bills", homeAbbr: "MIA", awayAbbr: "BUF",
            homeShort: "Dolphins", awayShort: "Bills",
            broadcasts: [GameBroadcast(name: "CBS", market: "national")]
        )
        let local = LiveChannel(key: "cbs2", playlistID: "p", name: "CBS 2", tvgID: nil, tvgName: nil, logo: nil, group: "Locals", number: 2, streamURL: "http://local", hlsURL: nil, userAgent: nil, referrer: nil, sortIndex: 0)
        let national = LiveChannel(key: "cbs", playlistID: "p", name: "CBS", tvgID: nil, tvgName: nil, logo: nil, group: "Networks", number: 5, streamURL: "http://cbs", hlsURL: nil, userAgent: nil, referrer: nil, sortIndex: 1)
        let other = LiveChannel(key: "espn", playlistID: "p", name: "ESPN", tvgID: nil, tvgName: nil, logo: nil, group: "Sports", number: 8, streamURL: "http://espn", hlsURL: nil, userAgent: nil, referrer: nil, sortIndex: 2)
        let listing = EpgProgramme(channelID: "cbs", start: start, stop: start.addingTimeInterval(3 * 3600), title: "NFL Football", subtitle: "Bills at Dolphins", desc: nil, categories: ["Football"], season: nil, episode: nil, episodeLabel: nil, isNew: true, previouslyShown: false, icon: nil)
        let otherListing = EpgProgramme(channelID: "espn", start: start, stop: start.addingTimeInterval(3600), title: "SportsCenter", subtitle: nil, desc: nil, categories: ["Sports"], season: nil, episode: nil, episodeLabel: nil, isNew: true, previouslyShown: false, icon: nil)
        let found = SportsBroadcastMatch.find(
            games: [game],
            channels: [national, local, other],
            programmes: ["cbs2": [listing], "cbs": [listing], "espn": [otherListing]]
        )
        XCTAssertEqual(found["g1"]?.map(\.channel.name), ["CBS 2", "CBS"])
        XCTAssertEqual(found["g1"]?.first?.local, true)
    }

    func testSportsBroadcastIgnoresADifferentGameOnTheSameNetwork() {
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        let bills = ScoreboardGame(
            id: "bills", league: .nfl, name: "Buffalo Bills at Miami Dolphins", shortName: "BUF @ MIA",
            status: "", start: start, home: "Miami Dolphins", away: "Buffalo Bills",
            homeScore: "", awayScore: "", isLive: false,
            homeNick: "Dolphins", awayNick: "Bills", homeAbbr: "MIA", awayAbbr: "BUF",
            homeShort: "Dolphins", awayShort: "Bills",
            broadcasts: [GameBroadcast(name: "CBS", market: "national")]
        )
        let jets = ScoreboardGame(
            id: "jets", league: .nfl, name: "New York Jets at New England Patriots", shortName: "NYJ @ NE",
            status: "", start: start, home: "New England Patriots", away: "New York Jets",
            homeScore: "", awayScore: "", isLive: false,
            homeNick: "Patriots", awayNick: "Jets", homeAbbr: "NE", awayAbbr: "NYJ",
            homeShort: "Patriots", awayShort: "Jets",
            broadcasts: [GameBroadcast(name: "CBS", market: "national")]
        )
        let cbs = LiveChannel(key: "cbs", playlistID: "p", name: "CBS", tvgID: nil, tvgName: nil, logo: nil, group: "Networks", number: 5, streamURL: "http://cbs", hlsURL: nil, userAgent: nil, referrer: nil, sortIndex: 0)
        let listing = EpgProgramme(channelID: "cbs", start: start, stop: start.addingTimeInterval(3 * 3600), title: "NFL Football", subtitle: nil, desc: nil, categories: ["Football"], season: nil, episode: nil, episodeLabel: nil, isNew: true, previouslyShown: false, icon: nil)
        let found = SportsBroadcastMatch.find(games: [bills, jets], channels: [cbs], programmes: ["cbs": [listing]])
        XCTAssertEqual(found["bills"], [])
        XCTAssertEqual(found["jets"], [])
    }

    func testScoreboardDateParsesESPNTimes() {
        XCTAssertNotNil(SportsStore.parseDate("2027-01-01T01:15Z"))
        XCTAssertNotNil(SportsStore.parseDate("2027-01-03T18:00Z"))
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
}
