import SwiftUI

struct LiveTVView: View {
    @EnvironmentObject private var model: AppModel
    @State private var query = ""
    @State private var group: String?

    private var groups: [String] {
        Array(Set(model.channels.compactMap(\.group))).sorted()
    }

    private var filtered: [LiveChannel] {
        model.channels.filter { channel in
            let matchesGroup = group == nil || channel.group == group
            let matchesQuery = query.isEmpty
                || channel.name.localizedCaseInsensitiveContains(query)
                || model.programmes(for: channel).contains { $0.title.localizedCaseInsensitiveContains(query) }
            return matchesGroup && matchesQuery
        }
        .sorted { lhs, rhs in
            switch (lhs.number, rhs.number) {
            case let (left?, right?) where left != right:
                return left < right
            default:
                return lhs.name.localizedCaseInsensitiveCompare(rhs.name) == .orderedAscending
            }
        }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if model.loadingLive {
                    ProgressView("Loading guide…").padding(.vertical, 6)
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        chip("All", selected: group == nil) { group = nil }
                        ForEach(groups, id: \.self) { name in
                            chip(name, selected: group == name) { group = name }
                        }
                    }
                    .padding(.horizontal)
                    .padding(.vertical, 8)
                }
                TVGuideView(channels: filtered)
            }
            .background(SableBackground())
            .navigationTitle("Guide")
            .searchable(text: $query, prompt: "Channel or show")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        Task { await model.refreshLive() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .accessibilityLabel("Refresh guide")
                }
            }
            .refreshable { await model.refreshLive() }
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
