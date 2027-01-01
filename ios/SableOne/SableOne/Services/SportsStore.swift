import Foundation

struct GameChannelMatch: Hashable, Identifiable {
    var channel: LiveChannel
    var programme: EpgProgramme?
    var reason: String
    var score: Int

    var id: String { channel.key }
}

enum SportsStore {
    static func scoreboard(league: SportsLeague) async -> [ScoreboardGame] {
        guard let path = league.espnPath,
              let url = URL(string: "https://site.api.espn.com/apis/site/v2/sports/\(path)/scoreboard") else { return [] }
        guard let data = try? await HTTPClient.data(from: url.absoluteString),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let events = root["events"] as? [[String: Any]] else { return [] }
        return events.compactMap(parseEvent(league: league))
            .sorted { lhs, rhs in
                if lhs.isLive != rhs.isLive { return lhs.isLive && !rhs.isLive }
                if lhs.isFinished != rhs.isFinished { return !lhs.isFinished && rhs.isFinished }
                return (lhs.start ?? .distantFuture) < (rhs.start ?? .distantFuture)
            }
    }

    static func parseEvent(league: SportsLeague) -> ([String: Any]) -> ScoreboardGame? {
        { event in
            let competitions = event["competitions"] as? [[String: Any]]
            let competition = competitions?.first
            let competitors = competition?["competitors"] as? [[String: Any]] ?? []
            let home = competitors.first { ($0["homeAway"] as? String) == "home" }
            let away = competitors.first { ($0["homeAway"] as? String) == "away" }
            let homeTeam = home?["team"] as? [String: Any]
            let awayTeam = away?["team"] as? [String: Any]
            let status = ((event["status"] as? [String: Any])?["type"] as? [String: Any])
            let state = status?["state"] as? String ?? ""
            let broadcasts = broadcastNames(competition)
            return ScoreboardGame(
                id: event["id"] as? String ?? UUID().uuidString,
                league: league,
                name: event["name"] as? String ?? "",
                shortName: event["shortName"] as? String ?? "",
                status: status?["shortDetail"] as? String ?? status?["detail"] as? String ?? "",
                start: (event["date"] as? String).flatMap(ESPNDate.parse),
                home: (homeTeam?["displayName"] as? String) ?? "Home",
                away: (awayTeam?["displayName"] as? String) ?? "Away",
                homeShort: (homeTeam?["shortDisplayName"] as? String) ?? (homeTeam?["name"] as? String) ?? "",
                awayShort: (awayTeam?["shortDisplayName"] as? String) ?? (awayTeam?["name"] as? String) ?? "",
                homeAbbr: (homeTeam?["abbreviation"] as? String) ?? "",
                awayAbbr: (awayTeam?["abbreviation"] as? String) ?? "",
                homeScore: home?["score"] as? String ?? "",
                awayScore: away?["score"] as? String ?? "",
                broadcasts: broadcasts,
                isLive: state == "in",
                isFinished: state == "post"
            )
        }
    }

    static func matches(
        for games: [ScoreboardGame],
        channels: [LiveChannel],
        programmes: [String: [EpgProgramme]]
    ) -> [String: [GameChannelMatch]] {
        let prepared = channels.map(PreparedChannel.init)
        var out: [String: [GameChannelMatch]] = [:]
        out.reserveCapacity(games.count)
        for game in games {
            out[game.id] = matchingChannels(for: game, channels: prepared, programmes: programmes)
        }
        return out
    }

    static func matchingChannels(
        for game: ScoreboardGame,
        channels: [LiveChannel],
        programmes: [String: [EpgProgramme]]
    ) -> [GameChannelMatch] {
        matchingChannels(for: game, channels: channels.map(PreparedChannel.init), programmes: programmes)
    }

    private static func matchingChannels(
        for game: ScoreboardGame,
        channels: [PreparedChannel],
        programmes: [String: [EpgProgramme]]
    ) -> [GameChannelMatch] {
        let away = teamTokens(display: game.away, short: game.awayShort, abbr: game.awayAbbr)
        let home = teamTokens(display: game.home, short: game.homeShort, abbr: game.homeAbbr)
        guard !away.isEmpty, !home.isEmpty else { return [] }
        let window = listingWindow(for: game)
        let networks = game.broadcasts.map(TextNorm.normalize).filter { $0.count >= 3 }
        var matches: [GameChannelMatch] = []

        for prepared in channels {
            let channel = prepared.channel
            if isReplay(prepared.name) { continue }
            let nameHasBoth = containsTeam(prepared.name, away) && containsTeam(prepared.name, home)
            let listing = bestListing(programmes[channel.key] ?? [], window: window, away: away, home: home)
            let networkHit = networks.contains { prepared.name.contains($0) }
            let score: Int
            let reason: String
            if nameHasBoth {
                score = 100
                reason = "Channel name"
            } else if let listing {
                score = listing.score
                reason = listing.programme.title
            } else if networkHit, listingCoversGame(programmes[channel.key] ?? [], window: window, game: game) {
                score = 60
                reason = game.broadcasts.first ?? "Broadcast"
            } else {
                continue
            }
            matches.append(GameChannelMatch(channel: channel, programme: listing?.programme, reason: reason, score: score))
        }

        return matches.sorted {
            if $0.score != $1.score { return $0.score > $1.score }
            return $0.channel.name.localizedCaseInsensitiveCompare($1.channel.name) == .orderedAscending
        }
    }

    private static func bestListing(
        _ programmes: [EpgProgramme],
        window: ClosedRange<Date>,
        away: [String],
        home: [String]
    ) -> (programme: EpgProgramme, score: Int)? {
        var best: (EpgProgramme, Int)?
        for programme in programmes {
            if programme.end < window.lowerBound { continue }
            if programme.start > window.upperBound { break }
            if isNonGame(programme) { continue }
            let text = TextNorm.normalize([programme.title, programme.subtitle, programme.desc].compactMap { $0 }.joined(separator: " "))
            guard containsTeam(text, away), containsTeam(text, home) else { continue }
            let overlapsStart = programme.start <= window.upperBound && programme.end >= window.lowerBound
            let score = overlapsStart ? 90 : 75
            if best == nil || score > best!.1 { best = (programme, score) }
        }
        return best.map { (programme: $0.0, score: $0.1) }
    }

    private static func listingCoversGame(_ programmes: [EpgProgramme], window: ClosedRange<Date>, game: ScoreboardGame) -> Bool {
        let league = TextNorm.normalize(game.league.rawValue)
        return programmes.contains { programme in
            guard programme.end >= window.lowerBound, programme.start <= window.upperBound, !isNonGame(programme) else { return false }
            let text = TextNorm.normalize(programme.title + " " + (programme.subtitle ?? ""))
            return text.contains(league) || containsTeam(text, teamTokens(display: game.away, short: game.awayShort, abbr: game.awayAbbr)) || containsTeam(text, teamTokens(display: game.home, short: game.homeShort, abbr: game.homeAbbr))
        }
    }

    private static func listingWindow(for game: ScoreboardGame) -> ClosedRange<Date> {
        let start = game.start ?? Date()
        let from = start.addingTimeInterval(-45 * 60)
        let until = start.addingTimeInterval(game.isLive ? 5 * 3600 : 4 * 3600)
        return from...until
    }

    private static func teamTokens(display: String, short: String, abbr: String) -> [String] {
        var tokens: [String] = []
        for raw in [display, short, abbr] {
            let token = TextNorm.normalize(raw)
            if token.count >= 2, !tokens.contains(token) { tokens.append(token) }
        }
        return tokens
    }

    private static func containsTeam(_ haystack: String, _ tokens: [String]) -> Bool {
        let padded = " \(haystack) "
        return tokens.contains { token in
            if token.count <= 3 {
                return padded.contains(" \(token) ")
            }
            return padded.contains(" \(token) ") || haystack.contains(token)
        }
    }

    private static func broadcastNames(_ competition: [String: Any]?) -> [String] {
        var names: [String] = []
        if let broadcasts = competition?["broadcasts"] as? [[String: Any]] {
            for item in broadcasts {
                for name in item["names"] as? [String] ?? [] where !names.contains(name) {
                    names.append(name)
                }
            }
        }
        if let geo = competition?["geoBroadcasts"] as? [[String: Any]] {
            for item in geo {
                if let name = (item["media"] as? [String: Any])?["shortName"] as? String, !names.contains(name) {
                    names.append(name)
                }
            }
        }
        return names
    }

    private static let replayText = try! NSRegularExpression(pattern: #"\b(?:replay|reair|rebroadcast|highlights|preview|recap|pregame|pre-game|postgame|post-game|sportscenter)\b"#, options: .caseInsensitive)

    private static func isReplay(_ text: String) -> Bool {
        replayText.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) != nil
    }

    private static func isNonGame(_ programme: EpgProgramme) -> Bool {
        programme.previouslyShown || isReplay(programme.title) || (programme.subtitle.map(isReplay) ?? false)
    }

    private struct PreparedChannel {
        var channel: LiveChannel
        var name: String

        init(_ channel: LiveChannel) {
            self.channel = channel
            self.name = TextNorm.normalize(channel.name + " " + (channel.group ?? ""))
        }
    }
}

enum ESPNDate {
    static func parse(_ raw: String) -> Date? {
        let fractional = ISO8601DateFormatter()
        fractional.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let date = fractional.date(from: raw) { return date }
        let basic = ISO8601DateFormatter()
        basic.formatOptions = [.withInternetDateTime]
        if let date = basic.date(from: raw) { return date }
        let noSeconds = DateFormatter()
        noSeconds.locale = Locale(identifier: "en_US_POSIX")
        noSeconds.timeZone = TimeZone(secondsFromGMT: 0)
        noSeconds.dateFormat = "yyyy-MM-dd'T'HH:mmXXXXX"
        if let date = noSeconds.date(from: raw) { return date }
        noSeconds.dateFormat = "yyyy-MM-dd'T'HH:mm:ssXXXXX"
        return noSeconds.date(from: raw)
    }
}

enum ChannelCategories {
    static func isSports(_ label: String) -> Bool {
        label.range(of: #"\b(?:SPORTS?|NFL|NHL|NBA|MLB|NCAA|ESPN|UFC|SOCCER|FOOTBALL)\b"#, options: [.regularExpression, .caseInsensitive]) != nil
    }
}
