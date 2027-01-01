import SwiftUI

struct LibraryView: View {
    @EnvironmentObject private var model: AppModel
    @State private var section = 0

    var body: some View {
        NavigationStack {
            VStack {
                Picker("Library", selection: $section) {
                    Text("Movies").tag(0)
                    Text("TV").tag(1)
                    Text("Recordings").tag(2)
                    Text("VOD").tag(3)
                }
                .pickerStyle(.segmented)
                .padding()

                if model.loadingLibrary { ProgressView().padding() }

                switch section {
                case 0:
                    movieGrid(model.library.filter { $0.role == .movies })
                case 1:
                    showList
                case 2:
                    recordingList
                default:
                    vodList
                }
            }
            .background(SableBackground())
            .navigationTitle("Library")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        Task {
                            await model.refreshLibrary()
                            await model.refreshVOD()
                        }
                    } label: { Image(systemName: "arrow.clockwise") }
                }
            }
        }
    }

    private func movieGrid(_ items: [LibraryItem]) -> some View {
        ScrollView {
            if items.isEmpty {
                empty("Add a NAS share in More → Library sources to see movies stored at home.")
            } else {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 12)], spacing: 12) {
                    ForEach(items) { item in
                        Button {
                            Task { await model.playLibrary(item) }
                        } label: {
                            VStack(alignment: .leading) {
                                RoundedRectangle(cornerRadius: 12)
                                    .fill(SableTheme.card)
                                    .aspectRatio(2/3, contentMode: .fit)
                                    .overlay(Text(item.title).font(.caption).padding(8), alignment: .bottomLeading)
                                Text(item.year.map(String.init) ?? "Movie")
                                    .font(.caption)
                                    .foregroundStyle(SableTheme.muted)
                            }
                        }
                        .foregroundStyle(.white)
                    }
                }
                .padding()
            }
        }
    }

    private var showList: some View {
        let shows = Library.groupShows(model.library)
        return List {
            if shows.isEmpty && model.series.isEmpty {
                empty("TV shows from your NAS and Xtream library appear here.")
            }
            ForEach(shows) { show in
                NavigationLink(show.name) {
                    ShowDetailView(show: show)
                }
            }
            ForEach(model.series) { item in
                NavigationLink(item.cleaned.displayTitle) {
                    VodSeriesDetail(series: item)
                }
            }
        }
        .scrollContentBackground(.hidden)
    }

    private var recordingList: some View {
        List(model.library.filter { $0.role == .recordings }) { item in
            Button(item.title) {
                Task { await model.playLibrary(item) }
            }
        }
        .scrollContentBackground(.hidden)
        .overlay {
            if model.library.filter({ $0.role == .recordings }).isEmpty {
                empty("Recordings saved to your NAS show up here.")
            }
        }
    }

    private var vodList: some View {
        List(model.movies) { movie in
            Button {
                model.playMovie(movie)
            } label: {
                HStack {
                    PosterArt(url: movie.icon, title: movie.name, width: 46, height: 68)
                    VStack(alignment: .leading) {
                        Text(movie.cleaned.displayTitle)
                        if let year = movie.cleaned.year {
                            Text(String(year)).font(.caption).foregroundStyle(SableTheme.muted)
                        }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .overlay {
            if model.movies.isEmpty {
                empty("Xtream movies appear here after a playlist login.")
            }
        }
    }

    private func empty(_ text: String) -> some View {
        Text(text)
            .multilineTextAlignment(.center)
            .foregroundStyle(SableTheme.muted)
            .padding()
    }
}

struct ShowDetailView: View {
    @EnvironmentObject private var model: AppModel
    let show: TvShow

    var body: some View {
        List {
            ForEach(show.seasons.keys.sorted(), id: \.self) { season in
                Section("Season \(season)") {
                    ForEach(show.seasons[season] ?? []) { episode in
                        Button(episode.title) {
                            Task { await model.playLibrary(episode.item) }
                        }
                    }
                }
            }
        }
        .navigationTitle(show.name)
    }
}

struct VodSeriesDetail: View {
    @EnvironmentObject private var model: AppModel
    let series: VodSeries
    @State private var episodes: [VodEpisode] = []
    @State private var error = ""

    var body: some View {
        List(episodes) { episode in
            Button("S\(episode.season)E\(episode.episode)  \(episode.title)") {
                model.playEpisode(series: series, episode: episode)
            }
        }
        .navigationTitle(series.cleaned.title)
        .task { await load() }
        .overlay { if !error.isEmpty { Text(error).padding() } }
    }

    private func load() async {
        guard let account = model.xtreamAccounts[series.playlistId] else { return }
        do {
            let json = try await HTTPClient.text(from: account.apiURL(action: "get_series_info") + "&series_id=\(series.seriesId)")
            episodes = XtreamParsing.episodes(json)
        } catch {
            self.error = error.localizedDescription
        }
    }
}
