import Foundation

enum SportsStore {
    static func scoreboard(league: SportsLeague) async -> [ScoreboardGame] {
        guard let path = league.espnPath,
              let url = URL(string: "https://site.api.espn.com/apis/site/v2/sports/\(path)/scoreboard") else { return [] }
        guard let data = try? await HTTPClient.data(from: url.absoluteString),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let events = root["events"] as? [[String: Any]] else { return [] }
        let now = Date()
        return events.compactMap { event in
            parse(event, league: league)
        }
        .filter { game in
            if game.isLive { return true }
            guard let start = game.start else { return !game.finished }
            return start >= now.addingTimeInterval(-36 * 3600)
        }
        .sorted { ($0.start ?? .distantFuture) < ($1.start ?? .distantFuture) }
    }

    static func parse(_ event: [String: Any], league: SportsLeague) -> ScoreboardGame? {
        let competitions = event["competitions"] as? [[String: Any]]
        let competition = competitions?.first
        let competitors = competition?["competitors"] as? [[String: Any]] ?? []
        let home = competitors.first { ($0["homeAway"] as? String) == "home" }
        let away = competitors.first { ($0["homeAway"] as? String) == "away" }
        let status = ((event["status"] as? [String: Any])?["type"] as? [String: Any])
        let state = status?["state"] as? String ?? ""
        let homeTeam = home?["team"] as? [String: Any]
        let awayTeam = away?["team"] as? [String: Any]
        return ScoreboardGame(
            id: event["id"] as? String ?? UUID().uuidString,
            league: league,
            name: event["name"] as? String ?? "",
            shortName: event["shortName"] as? String ?? "",
            status: status?["shortDetail"] as? String ?? status?["detail"] as? String ?? "",
            start: (event["date"] as? String).flatMap(parseDate),
            home: (homeTeam?["displayName"] as? String) ?? "Home",
            away: (awayTeam?["displayName"] as? String) ?? "Away",
            homeScore: home?["score"] as? String ?? "",
            awayScore: away?["score"] as? String ?? "",
            isLive: state == "in",
            finished: state == "post",
            homeNick: (homeTeam?["name"] as? String) ?? (homeTeam?["shortDisplayName"] as? String) ?? "",
            awayNick: (awayTeam?["name"] as? String) ?? (awayTeam?["shortDisplayName"] as? String) ?? "",
            homeAbbr: (homeTeam?["abbreviation"] as? String) ?? "",
            awayAbbr: (awayTeam?["abbreviation"] as? String) ?? "",
            homeShort: (homeTeam?["shortDisplayName"] as? String) ?? "",
            awayShort: (awayTeam?["shortDisplayName"] as? String) ?? "",
            broadcasts: broadcasts(in: competition)
        )
    }

    static func parseDate(_ raw: String) -> Date? {
        let iso = ISO8601DateFormatter()
        iso.formatOptions = [.withInternetDateTime]
        if let date = iso.date(from: raw) { return date }
        iso.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let date = iso.date(from: raw) { return date }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        for format in ["yyyy-MM-dd'T'HH:mmX", "yyyy-MM-dd'T'HH:mm:ssX", "yyyy-MM-dd'T'HH:mm:ss.SSSX"] {
            formatter.dateFormat = format
            if let date = formatter.date(from: raw) { return date }
        }
        return nil
    }

    private static func broadcasts(in competition: [String: Any]?) -> [GameBroadcast] {
        var found: [GameBroadcast] = []
        var seen = Set<String>()
        func add(_ name: String?, market: String) {
            let trimmed = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !trimmed.isEmpty else { return }
            let key = trimmed.lowercased() + "|" + market.lowercased()
            guard seen.insert(key).inserted else { return }
            found.append(GameBroadcast(name: trimmed, market: market))
        }
        for item in competition?["geoBroadcasts"] as? [[String: Any]] ?? [] {
            let market = ((item["market"] as? [String: Any])?["type"] as? String) ?? "national"
            let media = item["media"] as? [String: Any]
            add(media?["shortName"] as? String, market: market)
        }
        for item in competition?["broadcasts"] as? [[String: Any]] ?? [] {
            let market = (item["market"] as? String) ?? "national"
            for name in item["names"] as? [String] ?? [] {
                add(name, market: market)
            }
        }
        return found
    }
}

enum ChannelCategories {
    static func isSports(_ label: String) -> Bool {
        label.range(of: #"\b(?:SPORTS?|NFL|NHL|NBA|MLB|NCAA|ESPN|UFC|SOCCER|FOOTBALL)\b"#, options: [.regularExpression, .caseInsensitive]) != nil
    }
}
