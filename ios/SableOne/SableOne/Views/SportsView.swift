import SwiftUI

struct SportsView: View {
    @EnvironmentObject private var model: AppModel
    @State private var league: SportsLeague = .nfl
    @State private var games: [ScoreboardGame] = []
    @State private var loading = false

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
                if loading { ProgressView().padding() }
                List {
                    Section("Scoreboard") {
                        ForEach(games) { game in
                            VStack(alignment: .leading, spacing: 6) {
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
                                let matches = SportsStore.matchingChannels(for: game, channels: model.channels)
                                if let channel = matches.first {
                                    Button("Watch \(channel.name)") { model.play(channel: channel) }
                                        .font(.subheadline.weight(.semibold))
                                }
                            }
                            .padding(.vertical, 4)
                        }
                    }
                    Section("Sports channels") {
                        ForEach(model.channels.filter { SportsLeague.classify(($0.group ?? "") + " " + $0.name) == league || ChannelCategories.isSports($0.group ?? $0.name) }) { channel in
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
            .task(id: league) { await load() }
            .refreshable { await load() }
        }
    }

    private func load() async {
        loading = true
        games = await SportsStore.scoreboard(league: league)
        loading = false
    }
}
