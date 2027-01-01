import SwiftUI

struct SportsView: View {
    @EnvironmentObject private var model: AppModel
    @State private var league: SportsLeague = .nfl
    @State private var games: [ScoreboardGame] = []
    @State private var matches: [String: [GameChannelMatch]] = [:]
    @State private var loading = false
    @State private var matchGeneration = 0

    var body: some View {
        NavigationStack {
            VStack {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(SportsLeague.allCases.filter { $0 != .other }) { item in
                            Button(item.short) { league = item }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(league == item ? SableTheme.accent : SableTheme.card, in: Capsule())
                                .foregroundStyle(league == item ? Color.black : Color.white)
                        }
                    }
                    .padding(.horizontal)
                }
                if loading || model.loadingLive || model.loadingGuide {
                    ProgressView(model.loadingGuide ? "Matching games to the guide…" : "Loading games…")
                        .padding(.vertical, 6)
                }
                List {
                    Section("Scoreboard") {
                        ForEach(games) { game in
                            gameRow(game)
                        }
                    }
                    Section("Sports channels") {
                        ForEach(model.sportsChannels.filter {
                            let classified = SportsLeague.classify(($0.group ?? "") + " " + $0.name)
                            return classified == league || classified == .other
                        }) { channel in
                            Button(channel.name) { model.play(channel: channel) }
                        }
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
                .contentMargins(.bottom, 24, for: .scrollContent)
            }
            .background(SableBackground())
            .navigationTitle("Sports")
            .task(id: league) { await load(refreshChannels: false) }
            .refreshable { await load(refreshChannels: true) }
            .onChange(of: model.channels) { _, _ in rematch() }
            .onChange(of: model.loadingGuide) { _, loadingGuide in
                if !loadingGuide { rematch() }
            }
        }
    }

    private func gameRow(_ game: ScoreboardGame) -> some View {
        let found = matches[game.id] ?? []
        return VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(game.away)
                Spacer()
                Text(game.awayScore).fontWeight(.bold)
            }
            HStack {
                Text(game.home)
                Spacer()
                Text(game.homeScore).fontWeight(.bold)
            }
            Text(game.status)
                .font(.caption)
                .foregroundStyle(game.isLive ? SableTheme.live : SableTheme.muted)
            if !game.broadcasts.isEmpty {
                Text(game.broadcasts.joined(separator: " · "))
                    .font(.caption)
                    .foregroundStyle(SableTheme.muted)
            }
            if let best = found.first {
                Button(game.isLive || game.start.map({ $0 <= Date() }) == true ? "Watch \(best.channel.name)" : "Open \(best.channel.name)") {
                    model.play(channel: best.channel)
                }
                .font(.subheadline.weight(.semibold))
                if let programme = best.programme {
                    Text(programme.start.formatted(date: .omitted, time: .shortened) + " · " + programme.title)
                        .font(.caption)
                        .foregroundStyle(SableTheme.muted)
                } else {
                    Text(best.reason)
                        .font(.caption)
                        .foregroundStyle(SableTheme.muted)
                }
                ForEach(found.dropFirst().prefix(2)) { match in
                    Button("Also \(match.channel.name)") { model.play(channel: match.channel) }
                        .font(.caption)
                }
            } else if !game.isFinished {
                Text(missingChannelText)
                    .font(.caption)
                    .foregroundStyle(SableTheme.muted)
            }
        }
        .padding(.vertical, 4)
    }

    private var missingChannelText: String {
        if model.loadingLive || model.loadingGuide {
            return "Looking for the channel that will carry this game…"
        }
        if model.channels.isEmpty {
            return "Channels have not loaded yet."
        }
        return "No channel lists this game yet. Event channels often appear closer to the start. Pull to refresh."
    }

    private func load(refreshChannels: Bool) async {
        loading = true
        if refreshChannels || model.channels.isEmpty {
            await model.refreshLive()
        }
        games = await SportsStore.scoreboard(league: league)
        rematch()
        loading = false
    }

    private func rematch() {
        matchGeneration += 1
        let generation = matchGeneration
        let snapshotGames = games
        let snapshotChannels = model.channels
        let snapshotProgrammes = model.programmesByChannel
        Task {
            let computed = await Task.detached(priority: .userInitiated) {
                SportsStore.matches(for: snapshotGames, channels: snapshotChannels, programmes: snapshotProgrammes)
            }.value
            if generation == matchGeneration {
                matches = computed
            }
        }
    }
}
