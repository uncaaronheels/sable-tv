import Foundation
import SwiftUI

@MainActor
final class AppModel: ObservableObject {
    @Published var playlists: [PlaylistSource] = []
    @Published var channels: [LiveChannel] = []
    @Published var programmesByChannel: [String: [EpgProgramme]] = [:]
    @Published var movies: [VodMovie] = []
    @Published var series: [VodSeries] = []
    @Published var nasSources: [NasSource] = []
    @Published var library: [LibraryItem] = []
    @Published var favorites: [FavoriteItem] = []
    @Published var resume: [ResumePoint] = []
    @Published var shield: ShieldPairing?
    @Published var loadingLive = false
    @Published var loadingLibrary = false
    @Published var statusMessage = ""
    @Published var errorMessage = ""
    @Published var player: PlayRequest?
    @Published var selectedTab: AppTab = .live

    var xtreamAccounts: [String: XtreamAccount] = [:]

    init() {
        playlists = DiskStore.load([PlaylistSource].self, name: "playlists.json") ?? []
        nasSources = DiskStore.load([NasSource].self, name: "nas.json") ?? []
        favorites = DiskStore.load([FavoriteItem].self, name: "favorites.json") ?? []
        resume = DiskStore.load([ResumePoint].self, name: "resume.json") ?? []
        if let address = DiskStore.load(String.self, name: "shield-address.json"),
           let token = KeychainStore.get("shield-token") {
            shield = ShieldPairing(address: address, token: token)
        }
        for playlist in playlists where playlist.kind == .xtream {
            if let password = KeychainStore.get("xtream-\(playlist.id)"),
               let server = playlist.xtreamServer,
               let username = playlist.xtreamUsername {
                xtreamAccounts[playlist.id] = XtreamAccount(server: server, username: username, password: password, allowInsecureConnection: playlist.allowInsecureConnection)
            }
        }
    }

    var hasSources: Bool { !playlists.isEmpty || !nasSources.isEmpty }

    func persist() {
        DiskStore.save(playlists, name: "playlists.json")
        DiskStore.save(nasSources, name: "nas.json")
        DiskStore.save(favorites, name: "favorites.json")
        DiskStore.save(resume, name: "resume.json")
        if let shield {
            DiskStore.save(shield.address, name: "shield-address.json")
            KeychainStore.set(shield.token, account: "shield-token")
        }
    }

    func addDemoPlaylist() async {
        if !playlists.contains(where: { $0.id == "demo" }) {
            playlists.append(.demo())
            persist()
        }
        await refreshLive()
    }

    func savePlaylist(_ source: PlaylistSource, password: String?) async {
        if let index = playlists.firstIndex(where: { $0.id == source.id }) {
            playlists[index] = source
        } else {
            playlists.append(source)
        }
        if let password, source.kind == .xtream {
            KeychainStore.set(password, account: "xtream-\(source.id)")
            if let server = source.xtreamServer, let username = source.xtreamUsername {
                xtreamAccounts[source.id] = XtreamAccount(server: server, username: username, password: password, allowInsecureConnection: source.allowInsecureConnection)
            }
        }
        persist()
        await refreshLive()
        await refreshVOD()
    }

    func deletePlaylist(_ id: String) async {
        playlists.removeAll { $0.id == id }
        KeychainStore.delete("xtream-\(id)")
        xtreamAccounts[id] = nil
        persist()
        await refreshLive()
        await refreshVOD()
    }

    func saveNas(_ source: NasSource, password: String?) async {
        if let index = nasSources.firstIndex(where: { $0.id == source.id }) {
            nasSources[index] = source
        } else {
            nasSources.append(source)
        }
        if let password { KeychainStore.set(password, account: "smb-\(source.id)") }
        persist()
        await refreshLibrary()
    }

    func refreshAll() async {
        await refreshLive()
        await refreshVOD()
        await refreshLibrary()
    }

    func refreshLive() async {
        loadingLive = true
        errorMessage = ""
        defer { loadingLive = false }
        var loaded: [LiveChannel] = []
        var epgChannels: [EpgChannel] = []
        var epgProgrammes: [EpgProgramme] = []
        let now = Date()

        for playlist in playlists where playlist.enabled {
            do {
                switch playlist.kind {
                case .demo:
                    if let url = Bundle.main.url(forResource: "demo", withExtension: "m3u") {
                        let text = try String(contentsOf: url, encoding: .utf8)
                        loaded += M3UParser.parse(text, playlistID: playlist.id).channels
                        epgProgrammes += DemoGuide.programmes(now: now)
                        epgChannels += DemoGuide.channels()
                    }
                case .m3uURL:
                    guard let link = playlist.m3uURL, !link.isEmpty else { continue }
                    statusMessage = "Loading \(playlist.name)…"
                    let text = try await HTTPClient.text(from: link)
                    let parsed = M3UParser.parse(text, playlistID: playlist.id)
                    loaded += parsed.channels
                    let guides = playlist.epgURLs + parsed.epgURLs
                    for guide in guides {
                        if let parsedGuide = try? await loadGuide(guide, now: now) {
                            epgChannels += parsedGuide.channels
                            epgProgrammes += parsedGuide.programmes
                        }
                    }
                case .xtream:
                    guard let account = xtreamAccounts[playlist.id] else { continue }
                    statusMessage = "Connecting \(playlist.name)…"
                    let authJSON = try await HTTPClient.text(from: account.apiURL())
                    let auth = try XtreamParsing.auth(authJSON)
                    if auth.auth == 0 { throw HTTPStatusError(code: 401) }
                    async let catsJSON = HTTPClient.text(from: account.apiURL(action: "get_live_categories"))
                    async let streamsJSON = HTTPClient.text(from: account.apiURL(action: "get_live_streams"))
                    let cats = XtreamParsing.categories(try await catsJSON)
                    let streams = try XtreamParsing.streams(try await streamsJSON)
                    loaded += XtreamParsing.channels(account: account, playlistID: playlist.id, categories: cats, streams: streams, allowedFormats: auth.allowedOutputFormats)
                    if let parsedGuide = try? await loadGuide(account.epgURL, now: now) {
                        epgChannels += parsedGuide.channels
                        epgProgrammes += parsedGuide.programmes
                    }
                }
            } catch {
                errorMessage = error.localizedDescription
            }
        }

        channels = loaded
        programmesByChannel = mapProgrammes(channels: loaded, epgChannels: epgChannels, programmes: epgProgrammes)
        statusMessage = channels.isEmpty ? "" : "\(channels.count) channels"
    }

    func refreshVOD() async {
        var loadedMovies: [VodMovie] = []
        var loadedSeries: [VodSeries] = []
        for playlist in playlists where playlist.enabled && playlist.kind == .xtream {
            guard let account = xtreamAccounts[playlist.id] else { continue }
            if let json = try? await HTTPClient.text(from: account.apiURL(action: "get_vod_streams")) {
                loadedMovies += XtreamParsing.movies(json, playlistId: playlist.id)
            }
            if let json = try? await HTTPClient.text(from: account.apiURL(action: "get_series")) {
                loadedSeries += XtreamParsing.series(json, playlistId: playlist.id)
            }
        }
        movies = loadedMovies
        series = loadedSeries
    }

    func refreshLibrary() async {
        loadingLibrary = true
        defer { loadingLibrary = false }
        var items: [LibraryItem] = []
        for source in nasSources where source.enabled {
            let password = KeychainStore.get("smb-\(source.id)")
            do {
                items += try await NasClient.scan(source: source, password: password)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
        library = items
    }

    func programmes(for channel: LiveChannel) -> [EpgProgramme] {
        programmesByChannel[channel.key] ?? []
    }

    func nowPlaying(for channel: LiveChannel, at date: Date = Date()) -> EpgProgramme? {
        programmes(for: channel).first { $0.isLive(now: date) }
    }

    func nextPlaying(for channel: LiveChannel, at date: Date = Date()) -> EpgProgramme? {
        programmes(for: channel).first { $0.start > date }
    }

    func shieldMatches(for channel: LiveChannel, programme: EpgProgramme?) async throws -> ShieldListingMatch.Choice {
        guard let shield else {
            throw ShieldError("Pair your Shield in More → Shield recorder. The Shield records the show; this phone only sends the request.")
        }
        let raw = (programme?.title ?? channel.name).trimmingCharacters(in: .whitespacesAndNewlines)
        let query = String((raw.count >= 2 ? raw : channel.name).prefix(80))
        var rows = try await ShieldRemote.search(pairing: shield, query: query)
        var choice = ShieldListingMatch.choose(rows: rows, channel: channel.name, programme: programme)
        if choice.primary == nil && choice.alternatives.isEmpty, programme != nil, TextNorm.normalize(channel.name) != TextNorm.normalize(query) {
            let channelQuery = String(channel.name.prefix(80))
            if channelQuery.count >= 2 {
                rows += try await ShieldRemote.search(pairing: shield, query: channelQuery)
                choice = ShieldListingMatch.choose(rows: rows, channel: channel.name, programme: programme)
            }
        }
        return choice
    }

    func shieldMatches(for game: ScoreboardGame, channel: LiveChannel, programme: EpgProgramme?) async throws -> ShieldListingMatch.Choice {
        let listing = try await shieldMatches(for: channel, programme: programme)
        if listing.primary != nil || !listing.alternatives.isEmpty { return listing }
        guard let shield else {
            throw ShieldError("Pair your Shield in More → Shield recorder. The Shield records the show; this phone only sends the request.")
        }
        let teams = [game.awayNick, game.homeNick, game.away, game.home].filter { $0.count >= 3 }
        let query = String((teams.first ?? game.shortName).prefix(80))
        guard query.count >= 2 else { return listing }
        let rows = try await ShieldRemote.search(pairing: shield, query: query)
        return ShieldListingMatch.chooseGame(rows: rows, channel: channel.name, programme: programme, teams: teams, start: game.start)
    }

    func recordOnShield(_ row: ShieldSearchRow, extra: Bool, minutes: Int?) async throws -> String {
        guard let shield else {
            throw ShieldError("Pair your Shield in More → Shield recorder. The Shield records the show; this phone only sends the request.")
        }
        return try await ShieldRemote.record(pairing: shield, id: row.id, minutes: minutes, extra: extra)
    }

    func play(channel: LiveChannel) {
        let index = channels.firstIndex(of: channel)
        player = PlayRequest(
            id: channel.key,
            title: nowPlaying(for: channel)?.title ?? channel.name,
            url: channel.playbackURL,
            kind: .live,
            startAt: 0,
            artwork: channel.logo,
            userAgent: channel.userAgent,
            referrer: channel.referrer,
            channelIndex: index,
            channelKeys: channels.map(\.key)
        )
    }

    func playMovie(_ movie: VodMovie) {
        guard let account = xtreamAccounts[movie.playlistId] else { return }
        let resumeAt = resume.first { $0.id == movie.id }?.position ?? 0
        player = PlayRequest(
            id: movie.id,
            title: movie.cleaned.displayTitle,
            url: account.movieURL(streamID: movie.streamId, ext: movie.ext),
            kind: .vod,
            startAt: resumeAt,
            artwork: movie.icon,
            userAgent: nil,
            referrer: nil,
            channelIndex: nil,
            channelKeys: []
        )
    }

    func playEpisode(series: VodSeries, episode: VodEpisode) {
        guard let account = xtreamAccounts[series.playlistId] else { return }
        let id = "\(series.id):\(episode.id)"
        player = PlayRequest(
            id: id,
            title: "\(series.cleaned.title) · S\(episode.season)E\(episode.episode)",
            url: account.seriesURL(episodeID: episode.id, ext: episode.ext),
            kind: .vod,
            startAt: resume.first { $0.id == id }?.position ?? 0,
            artwork: episode.image ?? series.cover,
            userAgent: nil,
            referrer: nil,
            channelIndex: nil,
            channelKeys: []
        )
    }

    func playLibrary(_ item: LibraryItem) async {
        guard let source = nasSources.first(where: { $0.id == item.sourceId }) else { return }
        do {
            let url = try await NasClient.playbackURL(source: source, password: KeychainStore.get("smb-\(source.id)"), path: item.path)
            player = PlayRequest(
                id: item.id,
                title: item.title,
                url: url.absoluteString,
                kind: .file,
                startAt: resume.first { $0.id == item.id }?.position ?? 0,
                artwork: nil,
                userAgent: nil,
                referrer: nil,
                channelIndex: nil,
                channelKeys: []
            )
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func playAdjacent(delta: Int) {
        guard let current = player, current.kind == .live, let index = current.channelIndex else { return }
        let next = index + delta
        guard channels.indices.contains(next) else { return }
        play(channel: channels[next])
    }

    func rememberProgress(id: String, title: String, position: Double, duration: Double, artwork: String?, kind: String, url: String) {
        guard duration > 30, position > 5 else { return }
        resume.removeAll { $0.id == id }
        if position < duration - 20 {
            resume.insert(ResumePoint(id: id, title: title, position: position, duration: duration, updated: Date(), artwork: artwork, kind: kind, url: url), at: 0)
        }
        resume = Array(resume.prefix(40))
        persist()
    }

    func toggleFavorite(_ item: FavoriteItem) {
        if favorites.contains(where: { $0.id == item.id }) {
            favorites.removeAll { $0.id == item.id }
        } else {
            favorites.insert(item, at: 0)
        }
        persist()
    }

    func isFavorite(_ id: String) -> Bool {
        favorites.contains { $0.id == id }
    }

    private func loadGuide(_ url: String, now: Date) async throws -> (channels: [EpgChannel], programmes: [EpgProgramme]) {
        let data = try await HTTPClient.data(from: url)
        let parser = XmlTvParser()
        parser.keepFrom = now.addingTimeInterval(-2 * 3600)
        parser.keepUntil = now.addingTimeInterval(36 * 3600)
        try parser.parse(data)
        return (parser.channels, parser.programmes)
    }

    private func mapProgrammes(channels: [LiveChannel], epgChannels: [EpgChannel], programmes: [EpgProgramme]) -> [String: [EpgProgramme]] {
        let index = EpgIndex()
        epgChannels.forEach(index.add)
        var byEpg: [String: [EpgProgramme]] = [:]
        for programme in programmes {
            byEpg[programme.channelID.lowercased(), default: []].append(programme)
        }
        var mapped: [String: [EpgProgramme]] = [:]
        for channel in channels {
            if let epgID = ChannelMapper.epgID(channel, index: index) {
                mapped[channel.key] = (byEpg[epgID] ?? []).sorted { $0.start < $1.start }
            }
        }
        return mapped
    }
}

enum AppTab: Hashable {
    case live, library, sports, search, more
}

enum DemoGuide {
    static func channels() -> [EpgChannel] {
        [
            EpgChannel(id: "demo.bipbop", displayNames: ["BipBop"], icon: nil),
            EpgChannel(id: "demo.mux", displayNames: ["Mux Test"], icon: nil),
            EpgChannel(id: "demo.apple", displayNames: ["Apple Sample"], icon: nil),
        ]
    }

    static func programmes(now: Date) -> [EpgProgramme] {
        let start = GuideLayout.windowStart(now: now)
        let titles = [
            "demo.bipbop": ["Sable Demo Hour", "Coastal Weather", "Night Signal", "Harbor Lights", "Late Edition", "Open Water", "Signal Check", "Dawn Report"],
            "demo.mux": ["Big Buck Bunny", "Open Movie Desk", "Stream Lab", "Frame Test", "Color Bars", "Night Encode", "Sample Cut", "Morning Loop"],
            "demo.apple": ["Sample Reel", "Trailer Block", "Late Loop", "City Lights", "Studio Hour", "After Dark", "Preview Reel", "First Light"],
        ]
        var out: [EpgProgramme] = []
        for (channel, names) in titles {
            for (offset, title) in names.enumerated() {
                let slot = start.addingTimeInterval(TimeInterval(offset * 3600))
                out.append(
                    EpgProgramme(
                        channelID: channel,
                        start: slot,
                        stop: slot.addingTimeInterval(3600),
                        title: title,
                        subtitle: "Demo listing",
                        desc: "Public test stream used to check playback on this iPhone.",
                        categories: ["Demo"],
                        season: nil,
                        episode: nil,
                        episodeLabel: nil,
                        isNew: offset == 0,
                        previouslyShown: false,
                        icon: nil
                    )
                )
            }
        }
        return out
    }
}
