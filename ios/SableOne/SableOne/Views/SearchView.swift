import SwiftUI

struct SearchView: View {
    @EnvironmentObject private var model: AppModel
    @State private var query = ""

    var body: some View {
        NavigationStack {
            List {
                if query.count >= 2 {
                    Section("Channels") {
                        ForEach(model.channels.filter { $0.name.localizedCaseInsensitiveContains(query) }) { channel in
                            Button(channel.name) { model.play(channel: channel) }
                        }
                    }
                    Section("Guide") {
                        ForEach(guideHits, id: \.id) { hit in
                            Button {
                                model.play(channel: hit.channel)
                            } label: {
                                VStack(alignment: .leading) {
                                    Text(hit.programme.title)
                                    Text(hit.channel.name + " · " + hit.programme.start.formatted(date: .abbreviated, time: .shortened))
                                        .font(.caption)
                                        .foregroundStyle(SableTheme.muted)
                                }
                            }
                        }
                    }
                    Section("Library") {
                        ForEach(model.library.filter { $0.title.localizedCaseInsensitiveContains(query) }) { item in
                            Button(item.title) { Task { await model.playLibrary(item) } }
                        }
                        ForEach(model.movies.filter { $0.name.localizedCaseInsensitiveContains(query) }) { movie in
                            Button(movie.cleaned.displayTitle) { model.playMovie(movie) }
                        }
                    }
                } else {
                    Text("Search channels, guide listings, and your library.")
                        .foregroundStyle(SableTheme.muted)
                }
            }
            .scrollContentBackground(.hidden)
            .background(SableBackground())
            .navigationTitle("Search")
            .searchable(text: $query)
        }
    }

    private var guideHits: [(id: String, channel: LiveChannel, programme: EpgProgramme)] {
        var hits: [(id: String, channel: LiveChannel, programme: EpgProgramme)] = []
        let needle = query
        for channel in model.channels {
            for programme in model.programmes(for: channel) where programme.title.localizedCaseInsensitiveContains(needle) {
                hits.append((id: programme.id + channel.key, channel: channel, programme: programme))
                if hits.count >= 40 { return hits }
            }
        }
        return hits
    }
}
