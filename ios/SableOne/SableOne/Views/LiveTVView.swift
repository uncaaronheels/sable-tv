import SwiftUI

struct LiveTVView: View {
    @EnvironmentObject private var model: AppModel
    @State private var query = ""
    @State private var group: String?
    @State private var showGuide = false

    private var filtered: [LiveChannel] {
        model.channels.filter { channel in
            let matchesGroup = group == nil || channel.group == group
            let matchesQuery = query.isEmpty || channel.name.localizedCaseInsensitiveContains(query) || (model.nowPlaying(for: channel)?.title.localizedCaseInsensitiveContains(query) ?? false)
            return matchesGroup && matchesQuery
        }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("Live TV", selection: $showGuide) {
                    Text("Channels").tag(false)
                    Text("Guide").tag(true)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal)
                .padding(.top, 8)
                if showGuide {
                    GuideView()
                } else {
                    channelList
                }
            }
            .background(SableBackground())
            .navigationTitle(showGuide ? "Guide" : "Live TV")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        Task { await model.refreshLive() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                }
            }
        }
    }

    private var channelList: some View {
        VStack(spacing: 0) {
                if model.loadingLive {
                    ProgressView("Loading channels…").padding()
                } else if model.loadingGuide {
                    ProgressView("Loading guide…").padding(.vertical, 6)
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        chip("All", selected: group == nil) { group = nil }
                        ForEach(model.channelGroups, id: \.self) { name in
                            chip(name, selected: group == name) { group = name }
                        }
                    }
                    .padding(.horizontal)
                    .padding(.vertical, 8)
                }
                List(filtered) { channel in
                    Button {
                        model.play(channel: channel)
                    } label: {
                        ChannelRow(channel: channel)
                    }
                    .listRowBackground(Color.clear)
                    .swipeActions {
                        Button {
                            model.toggleFavorite(FavoriteItem(id: channel.key, title: channel.name, kind: "channel", artwork: channel.logo))
                        } label: {
                            Label("Favorite", systemImage: "star")
                        }
                        .tint(.yellow)
                    }
                }
                .listStyle(.plain)
                .contentMargins(.bottom, 24, for: .scrollContent)
                .refreshable { await model.refreshLive() }
                .searchable(text: $query, prompt: "Channel or show")
        }
    }

    private func chip(_ title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(selected ? SableTheme.accent : SableTheme.card, in: Capsule())
                .foregroundStyle(selected ? Color.black : Color.white)
        }
    }
}

struct ChannelRow: View {
    @EnvironmentObject private var model: AppModel
    let channel: LiveChannel

    var body: some View {
        let now = model.nowPlaying(for: channel)
        let next = model.nextPlaying(for: channel)
        HStack(spacing: 12) {
            PosterArt(url: channel.logo, title: channel.name)
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    if let number = channel.number {
                        Text("\(number)").foregroundStyle(SableTheme.muted).font(.caption)
                    }
                    Text(channel.name).font(.headline).foregroundStyle(.white).lineLimit(1)
                    if now != nil {
                        Text("LIVE").font(.caption2.weight(.bold)).foregroundStyle(SableTheme.live)
                    }
                }
                Text(now?.title ?? "No information")
                    .font(.subheadline)
                    .foregroundStyle(SableTheme.muted)
                    .lineLimit(1)
                if let now {
                    ProgressView(value: now.progress())
                        .tint(SableTheme.accent)
                }
                if let next {
                    Text("Next: \(next.title)")
                        .font(.caption)
                        .foregroundStyle(SableTheme.muted)
                        .lineLimit(1)
                }
            }
            Spacer()
            Image(systemName: "play.fill").foregroundStyle(SableTheme.accent)
        }
        .padding(.vertical, 4)
    }
}
