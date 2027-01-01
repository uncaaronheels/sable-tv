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
    @Published var loadingGuide = false
    @Published var loadingLibrary = false
    @Published var channelGroups: [String] = []
    @Published var sportsChannels: [LiveChannel] = []
    @Published var statusMessage = ""
    @Published var errorMessage = ""
    @Published var player: PlayRequest?
    @Published var selectedTab: AppTab = .live

    var xtreamAccounts: [String: XtreamAccount] = [:]
    private var nowByChannel: [String: EpgProgramme] = [:]
    private var nextByChannel: [String: EpgProgramme] = [:]
    private var clockTask: Task<Void, Never>?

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
        startGuideClock()
    }

    deinit {
        clockTask?.cancel()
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
        async let vod: Void = refreshVOD()
        async let library: Void = refreshLibrary()
        _ = await (vod, library)
    }

    func refreshLive() async {
        loadingLive = true
        loadingGuide = false
        errorMessage = ""
        var loaded: [LiveChannel] = []
        var guideURLs: [String] = []
        var demoProgrammes: [EpgProgramme] = []
        var demoChannels: [EpgChannel] = []
        let now = Date()

        for playlist in playlists where playlist.enabled {
            do {
                switch playlist.kind {
                case .demo:
                    if let url = Bundle.main.url(forResource: "demo", withExtension: "m3u") {
                        let text = try String(contentsOf: url, encoding: .utf8)
                        let playlistID = playlist.id
                        loaded += await Task.detached(priority: .userInitiated) {
                            M3UParser.parse(text, playlistID: playlistID).channels
                        }.value
                        demoProgrammes += DemoGuide.programmes(now: now)
                        demoChannels += DemoGuide.channels()
                    }
                case .m3uURL:
                    guard let link = playlist.m3uURL, !link.isEmpty else { continue }
                    statusMessage = "Loading \(playlist.name)…"
                    let text = try await HTTPClient.text(from: link)
                    let playlistID = playlist.id
                    let parsed = await Task.detached(priority: .userInitiated) {
                        M3UParser.parse(text, playlistID: playlistID)
                    }.value
                    loaded += parsed.channels
                    for guide in playlist.epgURLs + parsed.epgURLs where !guideURLs.contains(guide) {
                        guideURLs.append(guide)
                    }
                case .xtream:
                    guard let account = xtreamAccounts[playlist.id] else { continue }
                    statusMessage = "Connecting \(playlist.name)…"
                    let authJSON = try await HTTPClient.text(from: account.apiURL())
                    let auth = try XtreamParsing.auth(authJSON)
                    if auth.auth == 0 { throw HTTPStatusError(code: 401) }
                    async let catsJSON = HTTPClient.text(from: account.apiURL(action: "get_live_categories"))
                    async let streamsJSON = HTTPClient.text(from: account.apiURL(action: "get_live_streams"))
                    let categoriesJSON = try await catsJSON
                    let liveJSON = try await streamsJSON
                    let playlistID = playlist.id
                    let built = try await Task.detached(priority: .userInitiated) {
                        let cats = XtreamParsing.categories(categoriesJSON)
                        let streams = try XtreamParsing.streams(liveJSON)
                        return XtreamParsing.channels(account: account, playlistID: playlistID, categories: cats, streams: streams, allowedFormats: auth.allowedOutputFormats)
                    }.value
                    loaded += built
                    if !guideURLs.contains(account.epgURL) { guideURLs.append(account.epgURL) }
                }
            } catch {
                errorMessage = error.localizedDescription
            }
        }

        publishChannels(loaded)
        programmesByChannel = [:]
        rebuildNowNext(at: Date())
        loadingLive = false
        statusMessage = channels.isEmpty ? "" : "\(channels.count) channels"

        loadingGuide = true
        defer { loadingGuide = false }
        var epgChannels = demoChannels
        var epgProgrammes = demoProgrammes
        for guide in guideURLs {
            statusMessage = "Loading guide…"
            if let parsedGuide = try? await loadGuide(guide, now: now) {
                epgChannels += parsedGuide.channels
                epgProgrammes += parsedGuide.programmes
            }
        }
        let mapped = await mapProgrammes(channels: loaded, epgChannels: epgChannels, programmes: epgProgrammes)
        programmesByChannel = mapped
        rebuildNowNext(at: Date())
        statusMessage = channels.isEmpty ? "" : "\(channels.count) channels"
    }

    func refreshVOD() async {
        var loadedMovies: [VodMovie] = []
        var loadedSeries: [VodSeries] = []
        for playlist in playlists where playlist.enabled && playlist.kind == .xtream {
            guard let account = xtreamAccounts[playlist.id] else { continue }
            if let json = try? await HTTPClient.text(from: account.apiURL(action: "get_vod_streams")) {
                let playlistID = playlist.id
                loadedMovies += await Task.detached(priority: .utility) {
                    XtreamParsing.movies(json, playlistId: playlistID)
                }.value
            }
            if let json = try? await HTTPClient.text(from: account.apiURL(action: "get_series")) {
                let playlistID = playlist.id
                loadedSeries += await Task.detached(priority: .utility) {
                    XtreamParsing.series(json, playlistId: playlistID)
                }.value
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
        if abs(date.timeIntervalSinceNow) < 2 { return nowByChannel[channel.key] }
        return programmes(for: channel).first { $0.isLive(now: date) }
    }

    func nextPlaying(for channel: LiveChannel, at date: Date = Date()) -> EpgProgramme? {
        if abs(date.timeIntervalSinceNow) < 2 { return nextByChannel[channel.key] }
        return programmes(for: channel).first { $0.start > date }
    }

    func programmes(for channel: LiveChannel, on day: Date) -> [EpgProgramme] {
        let calendar = Calendar.current
        let start = calendar.startOfDay(for: day)
        let end = calendar.date(byAdding: .day, value: 1, to: start) ?? start.addingTimeInterval(86_400)
        return programmes(for: channel).filter { $0.end > start && $0.start < end }
    }

    func guideDays(limit: Int = 7) -> [Date] {
        let calendar = Calendar.current
        let today = calendar.startOfDay(for: Date())
        return (0..<limit).compactMap { calendar.date(byAdding: .day, value: $0, to: today) }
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
        return try await Task.detached(priority: .userInitiated) {
            let parser = XmlTvParser()
            parser.keepFrom = now.addingTimeInterval(-2 * 3600)
            parser.keepUntil = now.addingTimeInterval(7 * 24 * 3600)
            try parser.parse(data)
            return (parser.channels, parser.programmes)
        }.value
    }

    private func mapProgrammes(channels: [LiveChannel], epgChannels: [EpgChannel], programmes: [EpgProgramme]) async -> [String: [EpgProgramme]] {
        await Task.detached(priority: .userInitiated) {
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
        }.value
    }

    private func publishChannels(_ loaded: [LiveChannel]) {
        channels = loaded
        channelGroups = Array(Set(loaded.compactMap(\.group))).sorted()
        sportsChannels = loaded.filter { channel in
            SportsLeague.classify((channel.group ?? "") + " " + channel.name) != .other || ChannelCategories.isSports(channel.group ?? channel.name)
        }
    }

    private func rebuildNowNext(at date: Date) {
        var now: [String: EpgProgramme] = [:]
        var next: [String: EpgProgramme] = [:]
        now.reserveCapacity(programmesByChannel.count)
        next.reserveCapacity(programmesByChannel.count)
        for (key, programmes) in programmesByChannel {
            if let current = programmes.first(where: { $0.isLive(now: date) }) {
                now[key] = current
            }
            if let upcoming = programmes.first(where: { $0.start > date }) {
                next[key] = upcoming
            }
        }
        nowByChannel = now
        nextByChannel = next
    }

    private func startGuideClock() {
        clockTask?.cancel()
        clockTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 30_000_000_000)
                guard !Task.isCancelled else { return }
                self?.rebuildNowNext(at: Date())
            }
        }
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
        let start = GuideTime.floorToHalfHour(now.addingTimeInterval(-1800))
        let titles = [
            "demo.bipbop": ["Sable Demo Hour", "Coastal Weather", "Night Signal"],
            "demo.mux": ["Big Buck Bunny", "Open Movie Desk", "Stream Lab"],
            "demo.apple": ["Sample Reel", "Trailer Block", "Late Loop"],
        ]
        var out: [EpgProgramme] = []
        for (channel, names) in titles {
            for offset in 0..<48 {
                let title = names[offset % names.count]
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
