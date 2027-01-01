import Foundation

enum SportsStore {
    static func scoreboard(league: SportsLeague) async -> [ScoreboardGame] {
        guard let path = league.espnPath,
              let url = URL(string: "https://site.api.espn.com/apis/site/v2/sports/\(path)/scoreboard") else { return [] }
        guard let data = try? await HTTPClient.data(from: url.absoluteString),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let events = root["events"] as? [[String: Any]] else { return [] }
        return events.compactMap { event in
            let competitions = event["competitions"] as? [[String: Any]]
            let competitors = competitions?.first?["competitors"] as? [[String: Any]] ?? []
            let home = competitors.first { ($0["homeAway"] as? String) == "home" }
            let away = competitors.first { ($0["homeAway"] as? String) == "away" }
            let status = ((event["status"] as? [String: Any])?["type"] as? [String: Any])
            let state = status?["state"] as? String ?? ""
            return ScoreboardGame(
                id: event["id"] as? String ?? UUID().uuidString,
                league: league,
                name: event["name"] as? String ?? "",
                shortName: event["shortName"] as? String ?? "",
                status: status?["shortDetail"] as? String ?? status?["detail"] as? String ?? "",
                start: (event["date"] as? String).flatMap { ISO8601DateFormatter().date(from: $0) },
                home: ((home?["team"] as? [String: Any])?["displayName"] as? String) ?? "Home",
                away: ((away?["team"] as? [String: Any])?["displayName"] as? String) ?? "Away",
                homeScore: home?["score"] as? String ?? "",
                awayScore: away?["score"] as? String ?? "",
                isLive: state == "in"
            )
        }
    }

    static func matchingChannels(for game: ScoreboardGame, channels: [LiveChannel]) -> [LiveChannel] {
        let hay = TextNorm.normalize(game.shortName + " " + game.name + " " + game.home + " " + game.away)
        let words = hay.split(separator: " ").map(String.init).filter { $0.count >= 3 }
        return channels.filter { channel in
            let name = TextNorm.normalize(channel.name + " " + (channel.group ?? ""))
            if SportsLeague.classify(channel.group ?? channel.name) == game.league { return words.contains { name.contains($0) } || ChannelCategories.isSports(channel.group ?? "") }
            return words.filter { name.contains($0) }.count >= 2
        }
    }
}

enum ChannelCategories {
    static func isSports(_ label: String) -> Bool {
        label.range(of: #"\b(?:SPORTS?|NFL|NHL|NBA|MLB|NCAA|ESPN|UFC|SOCCER|FOOTBALL)\b"#, options: [.regularExpression, .caseInsensitive]) != nil
    }
}
