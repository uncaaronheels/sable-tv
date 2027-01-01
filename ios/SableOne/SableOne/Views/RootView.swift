import SwiftUI

struct RootView: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        ZStack {
            SableBackground()
            if model.hasSources {
                TabView(selection: $model.selectedTab) {
                    LiveTVView()
                        .tabItem { Label("Live TV", systemImage: "tv") }
                        .tag(AppTab.live)
                    LibraryView()
                        .tabItem { Label("Library", systemImage: "film") }
                        .tag(AppTab.library)
                    SportsView()
                        .tabItem { Label("Sports", systemImage: "sportscourt") }
                        .tag(AppTab.sports)
                    SearchView()
                        .tabItem { Label("Search", systemImage: "magnifyingglass") }
                        .tag(AppTab.search)
                    MoreView()
                        .tabItem { Label("More", systemImage: "ellipsis.circle") }
                        .tag(AppTab.more)
                }
                .tint(SableTheme.accent)
            } else {
                WelcomeView()
            }
        }
        .fullScreenCover(item: $model.player) { request in
            PlayerScreen(request: request)
                .environmentObject(model)
        }
        .overlay(alignment: .top) {
            if !model.errorMessage.isEmpty {
                Text(model.errorMessage)
                    .font(.footnote)
                    .padding(10)
                    .background(.red.opacity(0.85), in: Capsule())
                    .padding(.top, 8)
                    .onTapGesture { model.errorMessage = "" }
            }
        }
    }
}

struct WelcomeView: View {
    @EnvironmentObject private var model: AppModel
    @State private var showPlaylist = false

    var body: some View {
        VStack(spacing: 24) {
            Spacer()
            Image("LaunchLogo")
                .resizable()
                .scaledToFit()
                .frame(maxWidth: 280)
                .padding(.horizontal, 36)
                .accessibilityLabel("Sable One")
            Text("Live TV, your library, and Shield recordings on iPhone.")
                .multilineTextAlignment(.center)
                .foregroundStyle(SableTheme.muted)
                .padding(.horizontal, 32)
            Button("Add a playlist") { showPlaylist = true }
                .buttonStyle(SablePrimaryButton())
            Button("Try demo streams") {
                Task { await model.addDemoPlaylist() }
            }
            .foregroundStyle(SableTheme.accent)
            Spacer()
        }
        .sheet(isPresented: $showPlaylist) {
            PlaylistEditor(existing: nil)
                .environmentObject(model)
        }
    }
}

struct SablePrimaryButton: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .foregroundStyle(Color.black)
            .padding(.horizontal, 22)
            .padding(.vertical, 12)
            .background(SableTheme.accent.opacity(configuration.isPressed ? 0.7 : 1), in: Capsule())
    }
}
