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
        if programme == nil {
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
