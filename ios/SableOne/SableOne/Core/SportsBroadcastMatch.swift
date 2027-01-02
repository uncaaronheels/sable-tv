import Foundation

enum SportsBroadcastMatch {
    private static let replay = try! NSRegularExpression(pattern: #"\b(?:replay|rebroadcast|reair|highlights|preview|recap|pregame|pre-game|postgame|post-game|sportscenter)\b"#, options: .caseInsensitive)
    private static let localHint = try! NSRegularExpression(pattern: #"\b(?:[KW][A-Z]{2,3}|\d{1,2})\b"#, options: .caseInsensitive)

    static func find(games: [ScoreboardGame], channels: [LiveChannel], programmes: [String: [EpgProgramme]]) -> [String: [FoundBroadcast]] {
        var result: [String: [FoundBroadcast]] = [:]
        for game in games {
            result[game.id] = hits(for: game, games: games, channels: channels, programmes: programmes)
        }
        return result
    }

    static func hits(for game: ScoreboardGame, games: [ScoreboardGame], channels: [LiveChannel], programmes: [String: [EpgProgramme]]) -> [FoundBroadcast] {
        var found: [FoundBroadcast] = []
        for channel in channels {
            let listings = programmes[channel.key] ?? []
            if let programme = listings.first(where: { namesBothTeams($0, game: game) && overlaps($0, game: game) && !isNoise($0) }) {
                found.append(FoundBroadcast(channel: channel, programme: programme, local: isLocal(channel, game: game), teamsNamed: true))
                continue
            }
            if namesBothTeams(channel.name + " " + (channel.tvgName ?? ""), game: game) {
                let live = listings.first { $0.isLive() && overlaps($0, game: game) }
                found.append(FoundBroadcast(channel: channel, programme: live, local: isLocal(channel, game: game), teamsNamed: true))
                continue
            }
            guard let broadcast = game.broadcasts.first(where: { carries(channel, broadcast: $0.name) }) else { continue }
            guard let programme = listings.first(where: { overlaps($0, game: game) && !isNoise($0) && looksLikeGame($0, game: game) }) else { continue }
            if ambiguous(game: game, games: games, broadcast: broadcast.name) && !namesBothTeams(programme, game: game) { continue }
            found.append(FoundBroadcast(channel: channel, programme: programme, local: broadcast.isLocal || isLocal(channel, game: game), teamsNamed: namesBothTeams(programme, game: game)))
        }
        return found.sorted { lhs, rhs in
            if lhs.local != rhs.local { return lhs.local && !rhs.local }
            if lhs.teamsNamed != rhs.teamsNamed { return lhs.teamsNamed && !rhs.teamsNamed }
            return lhs.channel.name.localizedCaseInsensitiveCompare(rhs.channel.name) == .orderedAscending
        }
    }

    static func carries(_ channel: LiveChannel, broadcast: String) -> Bool {
        let wanted = networkKey(broadcast)
        guard wanted.count >= 2 else { return false }
        let label = networkKey(channel.name + " " + (channel.tvgName ?? ""))
        if label == wanted { return true }
        let padded = " " + label + " "
        return padded.contains(" " + wanted + " ")
    }

    private static func isLocal(_ channel: LiveChannel, game: ScoreboardGame) -> Bool {
        if game.broadcasts.contains(where: { $0.isLocal && carries(channel, broadcast: $0.name) }) { return true }
        guard game.broadcasts.contains(where: { !$0.isLocal && carries(channel, broadcast: $0.name) }) else { return false }
        let label = channel.name + " " + (channel.tvgName ?? "")
        let range = NSRange(label.startIndex..<label.endIndex, in: label)
        return localHint.firstMatch(in: label, range: range) != nil
    }

    private static func ambiguous(game: ScoreboardGame, games: [ScoreboardGame], broadcast: String) -> Bool {
        guard let start = game.start else { return false }
        return games.contains { other in
            guard other.id != game.id, let otherStart = other.start else { return false }
            guard abs(otherStart.timeIntervalSince(start)) <= 1800 else { return false }
            return other.broadcasts.contains { networkKey($0.name) == networkKey(broadcast) }
        }
    }

    private static func overlaps(_ programme: EpgProgramme, game: ScoreboardGame) -> Bool {
        guard let start = game.start else { return programme.isLive() }
        let windowStart = start.addingTimeInterval(-20 * 60)
        let windowEnd = start.addingTimeInterval(4.5 * 3600)
        return programme.start < windowEnd && programme.end > windowStart
    }

    private static func namesBothTeams(_ programme: EpgProgramme, game: ScoreboardGame) -> Bool {
        namesBothTeams([programme.title, programme.subtitle, programme.desc].compactMap { $0 }.joined(separator: " "), game: game)
    }

    private static func namesBothTeams(_ text: String, game: ScoreboardGame) -> Bool {
        teamHit(text, names: teamNames(game.away, game.awayNick, game.awayShort, game.awayAbbr))
            && teamHit(text, names: teamNames(game.home, game.homeNick, game.homeShort, game.homeAbbr))
    }

    private static func teamNames(_ full: String, _ nick: String, _ short: String, _ abbr: String) -> [String] {
        [full, nick, short, abbr].map(TextNorm.normalize).filter { !$0.isEmpty }
    }

    private static func teamHit(_ text: String, names: [String]) -> Bool {
        let padded = " " + TextNorm.normalize(text) + " "
        return names.contains { name in
            if name.count <= 3 { return padded.contains(" " + name + " ") }
            return name.count >= 4 && padded.contains(" " + name + " ")
        }
    }

    private static func looksLikeGame(_ programme: EpgProgramme, game: ScoreboardGame) -> Bool {
        if namesBothTeams(programme, game: game) { return true }
        let text = [programme.title, programme.subtitle, programme.categories.joined(separator: " ")].compactMap { $0 }.joined(separator: " ")
        if SportsLeague.classify(text) == game.league { return true }
        let normalized = " " + TextNorm.normalize(text) + " "
        switch game.league {
        case .nfl, .ncaaf: return normalized.contains(" football ") || normalized.contains(" nfl ") || normalized.contains(" ncaa ")
        case .nba, .ncaab: return normalized.contains(" basketball ") || normalized.contains(" nba ")
        case .nhl: return normalized.contains(" hockey ") || normalized.contains(" nhl ")
        case .mlb: return normalized.contains(" baseball ") || normalized.contains(" mlb ")
        case .other: return false
        }
    }

    private static func isNoise(_ programme: EpgProgramme) -> Bool {
        if programme.previouslyShown { return true }
        let text = [programme.title, programme.subtitle].compactMap { $0 }.joined(separator: " ")
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        return replay.firstMatch(in: text, range: range) != nil
    }

    private static func networkKey(_ raw: String) -> String {
        var text = TextNorm.normalize(raw)
        let aliases = [
            "fox sports 1": "fs1", "fox sports1": "fs1",
            "fox sports 2": "fs2", "fox sports2": "fs2",
            "cbs sports network": "cbssn", "cbs sports": "cbssn",
            "nbc sports": "nbc sports",
            "espn plus": "espn+", "espn+": "espn+",
            "prime video": "prime video",
        ]
        if let alias = aliases[text] { return alias }
        for suffix in [" hd", " fhd", " uhd", " sd", " 4k", " tv"] where text.hasSuffix(suffix) {
            text = String(text.dropLast(suffix.count))
        }
        if text == "fox" { return "fox" }
        return text
    }
}
