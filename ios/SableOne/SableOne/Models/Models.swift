import Foundation

struct LiveChannel: Identifiable, Hashable, Codable {
    var key: String
    var playlistID: String
    var name: String
    var tvgID: String?
    var tvgName: String?
    var logo: String?
    var group: String?
    var number: Int?
    var streamURL: String
    var hlsURL: String?
    var userAgent: String?
    var referrer: String?
    var sortIndex: Int

    var id: String { key }
    var playbackURL: String { hlsURL ?? streamURL }
    var initials: String { ChannelNames.initials(name) }
}

struct EpgChannel: Hashable {
    var id: String
    var displayNames: [String]
    var icon: String?
}

struct EpgProgramme: Identifiable, Hashable, Codable {
    var channelID: String
    var start: Date
    var stop: Date?
    var title: String
    var subtitle: String?
    var desc: String?
    var categories: [String]
    var season: Int?
    var episode: Int?
    var episodeLabel: String?
    var isNew: Bool
    var previouslyShown: Bool
    var icon: String?

    var id: String { "\(channelID)@\(Int(start.timeIntervalSince1970))" }
    var end: Date { stop ?? start.addingTimeInterval(1800) }

    func progress(now: Date = Date()) -> Double {
        let total = end.timeIntervalSince(start)
        guard total > 0 else { return 0 }
        return min(1, max(0, now.timeIntervalSince(start) / total))
    }

    func isLive(now: Date = Date()) -> Bool {
        now >= start && now < end
    }
}

enum PlaylistKind: String, Codable, CaseIterable, Identifiable {
    case m3uURL
    case xtream
    case demo

    var id: String { rawValue }
    var label: String {
        switch self {
        case .m3uURL: return "M3U link"
        case .xtream: return "Xtream login"
        case .demo: return "Demo streams"
        }
    }
}

struct PlaylistSource: Identifiable, Hashable, Codable {
    var id: String
    var name: String
    var kind: PlaylistKind
    var m3uURL: String?
    var xtreamServer: String?
    var xtreamUsername: String?
    var epgURLs: [String]
    var enabled: Bool
    var allowInsecureConnection: Bool

    static func demo() -> PlaylistSource {
        PlaylistSource(
            id: "demo",
            name: "Sable Demo",
            kind: .demo,
            m3uURL: nil,
            xtreamServer: nil,
            xtreamUsername: nil,
            epgURLs: [],
            enabled: true,
            allowInsecureConnection: false
        )
    }
}

struct XtreamAccount: Hashable {
    var server: String
    var username: String
    var password: String
    var allowInsecureConnection: Bool

    var baseURL: String {
        var s = server.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: " ", with: "")
        let lower = s.lowercased()
        if !lower.hasPrefix("http://") && !lower.hasPrefix("https://") {
            s = "https://\(s)"
        }
        s = s.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        for suffix in ["/player_api.php", "/get.php", "/xmltv.php", "/c/", "/live/"] {
            if let range = s.range(of: suffix, options: .caseInsensitive) {
                s = String(s[..<range.lowerBound])
            }
        }
        return s.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
    }

    func apiURL(action: String? = nil) -> String {
        var items = [
            URLQueryItem(name: "username", value: username.trimmingCharacters(in: .whitespaces)),
            URLQueryItem(name: "password", value: password.trimmingCharacters(in: .whitespaces)),
        ]
        if let action { items.append(URLQueryItem(name: "action", value: action)) }
        var components = URLComponents(string: "\(baseURL)/player_api.php") ?? URLComponents()
        components.queryItems = items
        return components.string ?? "\(baseURL)/player_api.php"
    }

    var epgURL: String {
        var components = URLComponents(string: "\(baseURL)/xmltv.php") ?? URLComponents()
        components.queryItems = [
            URLQueryItem(name: "username", value: username),
            URLQueryItem(name: "password", value: password),
        ]
        return components.string ?? "\(baseURL)/xmltv.php"
    }

    func streamURL(streamID: String, ext: String) -> String {
        "\(baseURL)/live/\(Self.pathEscape(username))/\(Self.pathEscape(password))/\(streamID).\(ext)"
    }

    func movieURL(streamID: String, ext: String) -> String {
        "\(baseURL)/movie/\(Self.pathEscape(username))/\(Self.pathEscape(password))/\(streamID).\(ext)"
    }

    func seriesURL(episodeID: String, ext: String) -> String {
        "\(baseURL)/series/\(Self.pathEscape(username))/\(Self.pathEscape(password))/\(episodeID).\(ext)"
    }

    static func pathEscape(_ s: String) -> String {
        // Match Android URLEncoder path segments: encode reserved characters such as @.
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._*")
        return s.addingPercentEncoding(withAllowedCharacters: allowed) ?? s
    }
}

struct VodMovie: Identifiable, Hashable, Codable {
    var playlistId: String
    var streamId: String
    var name: String
    var icon: String?
    var rating: Double?
    var categoryId: String?
    var ext: String
    var added: Int?

    var id: String { "\(playlistId):\(streamId)" }
    var cleaned: CleanedTitle { TitleCleaner.clean(name) }
}

struct VodSeries: Identifiable, Hashable, Codable {
    var playlistId: String
    var seriesId: String
    var name: String
    var cover: String?
    var plot: String?
    var rating: Double?
    var categoryId: String?

    var id: String { "\(playlistId):\(seriesId)" }
    var cleaned: CleanedTitle { TitleCleaner.clean(name) }
}

struct VodEpisode: Identifiable, Hashable, Codable {
    var id: String
    var season: Int
    var episode: Int
    var title: String
    var ext: String
    var plot: String?
    var image: String?
}

enum FolderRole: String, Codable, CaseIterable, Identifiable {
    case movies = "Movies"
    case tv = "TV Shows"
    case recordings = "Recordings"
    case auto = "Mixed (detect)"
    case ignore = "Ignore"

    var id: String { rawValue }
}

struct LibraryFolder: Hashable, Codable {
    var path: String
    var role: FolderRole
}

struct NasSource: Identifiable, Hashable, Codable {
    var id: String
    var name: String
    var host: String
    var share: String
    var username: String
    var domain: String
    var folders: [LibraryFolder]
    var enabled: Bool

    static func defaults() -> [LibraryFolder] {
        [
            LibraryFolder(path: "/Shared Movies", role: .movies),
            LibraryFolder(path: "/Shared Television Series", role: .tv),
            LibraryFolder(path: "/Recordings", role: .recordings),
        ]
    }
}

struct LibraryItem: Identifiable, Hashable, Codable {
    var sourceId: String
    var path: String
    var size: Int64
    var modified: TimeInterval
    var role: FolderRole
    var rootFolder: String

    var id: String { "\(sourceId):\(path)" }
    var fileName: String { NasPath.lastComponent(path) }
    var cleaned: CleanedTitle { Library.bestTitle(path: path, role: role) }
    var title: String { cleaned.displayTitle }
    var year: Int? { cleaned.year }
}

struct TvShow: Identifiable, Hashable {
    var name: String
    var seasons: [Int: [TvEpisode]]
    var sourceId: String

    var id: String { "\(sourceId)|\(TextNorm.normalize(name))" }
    var episodeCount: Int { seasons.values.reduce(0) { $0 + $1.count } }
}

struct TvEpisode: Identifiable, Hashable {
    var item: LibraryItem
    var season: Int
    var episode: Int?
    var title: String

    var id: String { item.id }
}

struct CleanedTitle: Hashable {
    var title: String
    var year: Int?
    var episode: String?

    var displayTitle: String {
        if let episode { return "\(title) · \(episode)" }
        return title
    }
}

struct ResumePoint: Hashable, Codable {
    var id: String
    var title: String
    var position: Double
    var duration: Double
    var updated: Date
    var artwork: String?
    var kind: String
    var url: String
}

struct FavoriteItem: Identifiable, Hashable, Codable {
    var id: String
    var title: String
    var kind: String
    var artwork: String?
}

struct ShieldPairing: Hashable, Codable {
    var address: String
    var token: String
}

enum PlayKind: String, Codable {
    case live
    case file
    case vod
}

struct PlayRequest: Identifiable, Hashable {
    var id: String
    var title: String
    var url: String
    var kind: PlayKind
    var startAt: Double
    var artwork: String?
    var userAgent: String?
    var referrer: String?
    var channelIndex: Int?
    var channelKeys: [String]
}

enum SportsLeague: String, CaseIterable, Identifiable, Codable {
    case nfl = "NFL"
    case nba = "NBA"
    case nhl = "NHL"
    case mlb = "MLB"
    case ncaab = "NCAA Basketball"
    case ncaaf = "NCAA Football"
    case other = "Other"

    var id: String { rawValue }
    var short: String {
        switch self {
        case .ncaab: return "NCAA BB"
        case .ncaaf: return "NCAA FB"
        default: return rawValue
        }
    }

    var espnPath: String? {
        switch self {
        case .nfl: return "football/nfl"
        case .nba: return "basketball/nba"
        case .nhl: return "hockey/nhl"
        case .mlb: return "baseball/mlb"
        case .ncaab: return "basketball/mens-college-basketball"
        case .ncaaf: return "football/college-football"
        case .other: return nil
        }
    }

    static func classify(_ text: String) -> SportsLeague {
        let t = " " + text.uppercased()
            .replacingOccurrences(of: "|", with: " ")
            .replacingOccurrences(of: ":", with: " ")
            .replacingOccurrences(of: "-", with: " ")
            .replacingOccurrences(of: "_", with: " ") + " "
        func has(_ words: String...) -> Bool { words.contains { t.contains($0) } }
        if has("NCAAF", "NCAA FOOTBALL", "COLLEGE FOOTBALL", " CFB ", "CFB ") { return .ncaaf }
        if has("NCAAB", "NCAA BASKETBALL", "COLLEGE BASKETBALL", " CBB ", "MARCH MADNESS") { return .ncaab }
        if has("NFL", "REDZONE", "RED ZONE") { return .nfl }
        if has("NBA") { return .nba }
        if has("NHL") { return .nhl }
        if has("MLB") { return .mlb }
        return .other
    }
}

struct GameBroadcast: Hashable {
    var name: String
    var market: String

    var isLocal: Bool {
        let value = market.lowercased()
        return value == "home" || value == "away"
    }
}

struct ScoreboardGame: Identifiable, Hashable {
    var id: String
    var league: SportsLeague
    var name: String
    var shortName: String
    var status: String
    var start: Date?
    var home: String
    var away: String
    var homeScore: String
    var awayScore: String
    var isLive: Bool
    var finished: Bool = false
    var homeNick: String = ""
    var awayNick: String = ""
    var homeAbbr: String = ""
    var awayAbbr: String = ""
    var homeShort: String = ""
    var awayShort: String = ""
    var broadcasts: [GameBroadcast] = []

    var listedOn: String {
        let names = broadcasts.map(\.name).filter { !$0.isEmpty }
        var seen = Set<String>()
        let unique = names.filter { seen.insert($0.lowercased()).inserted }
        return unique.joined(separator: ", ")
    }
}

struct FoundBroadcast: Identifiable, Hashable {
    var channel: LiveChannel
    var programme: EpgProgramme?
    var local: Bool
    var teamsNamed: Bool

    var id: String { channel.key + "|" + (programme?.id ?? "live") }
}

struct ShieldJob: Identifiable, Hashable {
    var id: String { "\(title)-\(channel)-\(start.timeIntervalSince1970)" }
    var title: String
    var channel: String
    var start: Date
    var end: Date
    var status: String
    var conflict: Bool
}

struct ShieldSearchRow: Identifiable, Hashable {
    var id: String
    var channel: String
    var title: String?
    var detail: String?
    var start: Date?
    var end: Date?
    var replay: Bool
}
