import SwiftUI

struct SportsView: View {
    @EnvironmentObject private var model: AppModel
    @State private var league: SportsLeague = .nfl
    @State private var games: [ScoreboardGame] = []
    @State private var broadcasts: [String: [FoundBroadcast]] = [:]
    @State private var loading = false
    @State private var selected: ScoreboardGame?

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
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
                    .padding(.vertical, 8)
                }
                if loading { ProgressView("Loading \(league.short) games…").padding() }
                List {
                    if !loading && games.isEmpty {
                        Text("No \(league.short) games on the scoreboard.")
                            .foregroundStyle(SableTheme.muted)
                            .listRowBackground(Color.clear)
                    }
                    ForEach(games) { game in
                        Button {
                            selected = game
                        } label: {
                            gameRow(game)
                        }
                        .listRowBackground(Color.clear)
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
                .contentMargins(.bottom, 24, for: .scrollContent)
            }
            .background(SableBackground())
            .navigationTitle(league.short)
            .task(id: league) { await load() }
            .refreshable { await load() }
            .onChange(of: model.channels.count) { _, _ in Task { await rematch() } }
            .onChange(of: model.programmesByChannel.count) { _, _ in Task { await rematch() } }
            .sheet(item: $selected) { game in
                SportsGameSheet(game: game, broadcasts: broadcasts[game.id] ?? [])
                    .environmentObject(model)
            }
        }
    }

    private func gameRow(_ game: ScoreboardGame) -> some View {
        let found = broadcasts[game.id] ?? []
        return VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(game.away).foregroundStyle(.white)
                Spacer()
                Text(game.awayScore).fontWeight(.bold).foregroundStyle(.white)
            }
            HStack {
                Text(game.home).foregroundStyle(.white)
                Spacer()
                Text(game.homeScore).fontWeight(.bold).foregroundStyle(.white)
            }
            Text(game.status)
                .font(.caption)
                .foregroundStyle(game.isLive ? SableTheme.live : SableTheme.muted)
            Text(broadcastLine(game, found: found))
                .font(.caption.weight(.semibold))
                .foregroundStyle(found.isEmpty ? SableTheme.muted : SableTheme.accent)
        }
        .padding(.vertical, 4)
    }

    private func broadcastLine(_ game: ScoreboardGame, found: [FoundBroadcast]) -> String {
        if let best = found.first {
            let prefix = best.local ? "Local · " : ""
            if found.count > 1 { return "\(prefix)\(best.channel.name) · \(found.count) broadcasts" }
            return prefix + best.channel.name
        }
        if !game.listedOn.isEmpty { return "Listed on \(game.listedOn) · not in your guide" }
        return "No broadcast found in your guide"
    }

    private func load() async {
        loading = true
        games = await SportsStore.scoreboard(league: league)
        await rematch()
        loading = false
    }

    private func rematch() async {
        let snapshot = games
        let channels = model.channels
        let programmes = model.programmesByChannel
        let found = await Task.detached {
            SportsBroadcastMatch.find(games: snapshot, channels: channels, programmes: programmes)
        }.value
        if games.map(\.id) == snapshot.map(\.id) {
            broadcasts = found
        }
    }
}

struct SportsGameSheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let game: ScoreboardGame
    let broadcasts: [FoundBroadcast]

    @State private var chosen: FoundBroadcast?
    @State private var extra = true
    @State private var busy = false
    @State private var notice = ""
    @State private var choices: [ShieldSearchRow] = []
    @State private var pending: ShieldSearchRow?
    @State private var confirm = false

    private var active: FoundBroadcast? { chosen ?? broadcasts.first }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(game.shortName.isEmpty ? game.name : game.shortName)
                        .font(.title2.weight(.bold))
                        .foregroundStyle(.white)
                    Text("\(game.away) \(game.awayScore)  ·  \(game.home) \(game.homeScore)")
                        .foregroundStyle(.white)
                    Text(game.status)
                        .foregroundStyle(game.isLive ? SableTheme.live : SableTheme.muted)
                    if let start = game.start {
                        Text(start.formatted(.dateTime.weekday(.abbreviated).month(.abbreviated).day().hour().minute()))
                            .foregroundStyle(SableTheme.muted)
                    }
                    if !game.listedOn.isEmpty {
                        Text("Listed on \(game.listedOn)")
                            .foregroundStyle(SableTheme.muted)
                    }

                    if broadcasts.isEmpty {
                        Text("No channel in your playlist is carrying this game.")
                            .foregroundStyle(SableTheme.muted)
                    } else {
                        Text(broadcasts.count == 1 ? "Broadcast" : "Broadcasts")
                            .font(.headline)
                            .foregroundStyle(.white)
                        ForEach(broadcasts) { item in
                            Button {
                                chosen = item
                            } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text((item.local ? "Local · " : "") + item.channel.name)
                                        .foregroundStyle(.white)
                                    if let programme = item.programme {
                                        Text(programme.title)
                                            .font(.caption)
                                            .foregroundStyle(SableTheme.muted)
                                    }
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12)
                                .background((active?.id == item.id ? SableTheme.accent.opacity(0.25) : SableTheme.card), in: RoundedRectangle(cornerRadius: 12))
                            }
                        }
                    }

                    if let active {
                        Button("Watch") {
                            model.play(channel: active.channel)
                            dismiss()
                        }
                        .buttonStyle(SablePrimaryButton())

                        if !game.finished {
                            Toggle("End 60 min after the listing", isOn: $extra)
                                .tint(SableTheme.accent)
                                .foregroundStyle(.white)
                            Button(busy ? "Sending to Shield…" : (game.isLive ? "Record on Shield" : "Schedule on Shield")) {
                                Task { await findRecording() }
                            }
                            .buttonStyle(SablePrimaryButton())
                            .disabled(busy)
                            Text("The Shield records this game. This phone only sends the request, so it does not need to stay on.")
                                .font(.footnote)
                                .foregroundStyle(SableTheme.muted)
                        }
                    }

                    if model.shield == nil {
                        NavigationLink("Pair Shield") { ShieldRemoteView() }
                            .foregroundStyle(SableTheme.accent)
                    }

                    if !choices.isEmpty {
                        Text("Shield listings")
                            .font(.headline)
                            .foregroundStyle(.white)
                        ForEach(choices) { row in
                            Button {
                                pending = row
                                confirm = true
                            } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(row.title ?? row.channel).foregroundStyle(.white)
                                    Text(row.channel).font(.caption).foregroundStyle(SableTheme.muted)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12)
                                .background(SableTheme.card, in: RoundedRectangle(cornerRadius: 12))
                            }
                        }
                    }

                    if !notice.isEmpty {
                        Text(notice).foregroundStyle(SableTheme.accent)
                    }
                }
                .padding(20)
            }
            .background(SableBackground())
            .navigationTitle("Game")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
            .onAppear { chosen = broadcasts.first }
            .alert("Record on Shield?", isPresented: $confirm, presenting: pending) { row in
                Button("Record") { Task { await send(row) } }
                Button("Cancel", role: .cancel) {}
            } message: { row in
                Text("\(row.title ?? row.channel) on \(row.channel)\nThe Shield records it. This phone does not stay on.")
            }
        }
    }

    private func findRecording() async {
        guard let active else { return }
        busy = true
        notice = ""
        choices = []
        defer { busy = false }
        do {
            let choice = try await model.shieldMatches(for: game, channel: active.channel, programme: active.programme)
            if let primary = choice.primary {
                pending = primary
                confirm = true
            } else if !choice.alternatives.isEmpty {
                choices = choice.alternatives
                notice = "Pick the Shield listing for this game."
            } else {
                notice = "The Shield guide does not list this game. Check that the Shield has the same channel and guide."
            }
        } catch {
            notice = error.localizedDescription
        }
    }

    private func send(_ row: ShieldSearchRow) async {
        busy = true
        defer { busy = false }
        do {
            let minutes = row.title == nil ? 240 : nil
            let title = try await model.recordOnShield(row, extra: extra, minutes: minutes)
            choices = []
            notice = "Shield saved \(title). You can close this phone."
        } catch {
            notice = error.localizedDescription
        }
    }
}
