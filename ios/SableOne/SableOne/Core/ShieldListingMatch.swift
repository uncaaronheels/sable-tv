import Foundation

enum ShieldListingMatch {
    struct Choice: Equatable {
        var primary: ShieldSearchRow?
        var alternatives: [ShieldSearchRow]
    }

    static func choose(rows: [ShieldSearchRow], channel: String, programme: EpgProgramme?, now: Date = Date()) -> Choice {
        let ranked = rows.compactMap { row -> (ShieldSearchRow, Int)? in
            let value = score(row, channel: channel, programme: programme, now: now)
            return value >= 80 ? (row, value) : nil
        }
        .sorted { lhs, rhs in
            if lhs.1 != rhs.1 { return lhs.1 > rhs.1 }
            return (lhs.0.start ?? .distantFuture) < (rhs.0.start ?? .distantFuture)
        }

        guard let best = ranked.first else { return Choice(primary: nil, alternatives: []) }
        let runnerUp = ranked.dropFirst().first?.1 ?? 0
        if ranked.count == 1 || best.1 >= runnerUp + 25 {
            return Choice(primary: best.0, alternatives: ranked.dropFirst().prefix(5).map(\.0))
        }
        return Choice(primary: nil, alternatives: ranked.prefix(6).map(\.0))
    }

    static func score(_ row: ShieldSearchRow, channel: String, programme: EpgProgramme?, now: Date) -> Int {
        let channelHit = namesMatch(row.channel, channel)
        guard let programme else {
            if channelHit && row.title == nil { return 140 }
            if channelHit, let start = row.start, let end = row.end, now >= start, now < end { return 100 }
            return 0
        }
        guard let title = row.title, titlesMatch(title, programme.title) else { return 0 }
        var value = titlesEqual(title, programme.title) ? 80 : 50
        if channelHit { value += 40 }
        if let start = row.start {
            let delta = abs(start.timeIntervalSince(programme.start))
            if delta <= 120 { value += 40 }
            else if delta <= 600 { value += 15 }
        }
        if let start = row.start, let end = row.end, start < programme.end, end > programme.start {
            value += 15
        }
        return value
    }

    static func namesMatch(_ left: String, _ right: String) -> Bool {
        let a = TextNorm.normalize(left)
        let b = TextNorm.normalize(right)
        guard !a.isEmpty, !b.isEmpty else { return false }
        if a == b { return true }
        let shorter = a.count <= b.count ? a : b
        let longer = a.count <= b.count ? b : a
        return shorter.count >= 3 && longer.contains(shorter)
    }

    static func chooseGame(rows: [ShieldSearchRow], channel: String, programme: EpgProgramme?, teams: [String], start: Date?) -> Choice {
        let words = teams.map(TextNorm.normalize).filter { $0.count >= 3 }
        let ranked = rows.compactMap { row -> (ShieldSearchRow, Int)? in
            var value = 0
            if namesMatch(row.channel, channel) { value += 40 }
            if let title = row.title {
                let normalized = TextNorm.normalize(title)
                if words.contains(where: { normalized.contains($0) }) { value += 35 }
                if let programme, titlesMatch(title, programme.title) { value += 25 }
            }
            let anchor = programme?.start ?? start
            if let anchor, let rowStart = row.start {
                let delta = abs(rowStart.timeIntervalSince(anchor))
                if delta <= 900 { value += 40 }
                else if delta <= 7200 { value += 15 }
            }
            if let programme, let rowStart = row.start, let rowEnd = row.end, rowStart < programme.end, rowEnd > programme.start {
                value += 15
            }
            return value >= 75 ? (row, value) : nil
        }
        .sorted { lhs, rhs in
            if lhs.1 != rhs.1 { return lhs.1 > rhs.1 }
            return (lhs.0.start ?? .distantFuture) < (rhs.0.start ?? .distantFuture)
        }
        guard let best = ranked.first else { return Choice(primary: nil, alternatives: []) }
        let runnerUp = ranked.dropFirst().first?.1 ?? 0
        if ranked.count == 1 || best.1 >= runnerUp + 25 {
            return Choice(primary: best.0, alternatives: ranked.dropFirst().prefix(5).map(\.0))
        }
        return Choice(primary: nil, alternatives: ranked.prefix(6).map(\.0))
    }

    private static func titlesEqual(_ left: String, _ right: String) -> Bool {
        TextNorm.normalize(left) == TextNorm.normalize(right)
    }

    private static func titlesMatch(_ left: String, _ right: String) -> Bool {
        let a = TextNorm.normalize(left)
        let b = TextNorm.normalize(right)
        guard a.count >= 2, b.count >= 2 else { return false }
        if a == b { return true }
        let shorter = a.count <= b.count ? a : b
        let longer = a.count <= b.count ? b : a
        return shorter.count >= 4 && longer.contains(shorter)
    }
}
