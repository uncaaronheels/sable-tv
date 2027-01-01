import AVKit
import SwiftUI

struct PlayerScreen: View {
    @EnvironmentObject private var model: AppModel
    let request: PlayRequest
    @State private var player = AVPlayer()
    @State private var showChrome = true

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            VideoPlayer(player: player)
                .ignoresSafeArea()
            VStack {
                HStack {
                    Button {
                        saveProgress()
                        model.player = nil
                    } label: {
                        Image(systemName: "xmark")
                            .font(.headline)
                            .padding(12)
                            .background(.black.opacity(0.45), in: Circle())
                    }
                    Spacer()
                    Text(request.title)
                        .font(.headline)
                        .lineLimit(1)
                    Spacer()
                    if request.kind == .live {
                        Button { model.playAdjacent(delta: -1) } label: {
                            Image(systemName: "chevron.up")
                                .padding(12)
                                .background(.black.opacity(0.45), in: Circle())
                        }
                        Button { model.playAdjacent(delta: 1) } label: {
                            Image(systemName: "chevron.down")
                                .padding(12)
                                .background(.black.opacity(0.45), in: Circle())
                        }
                    }
                }
                .foregroundStyle(.white)
                .padding()
                Spacer()
            }
            .opacity(showChrome ? 1 : 0)
        }
        .onAppear { start() }
        .onDisappear { saveProgress(); player.pause() }
        .onChange(of: request.id) { _, _ in
            saveProgress()
            start()
        }
        .onTapGesture { showChrome.toggle() }
        .statusBarHidden(true)
    }

    private func start() {
        guard let url = URL(string: request.url) else { return }
        var headers: [String: String] = [:]
        if let userAgent = request.userAgent { headers["User-Agent"] = userAgent }
        if let referrer = request.referrer { headers["Referer"] = referrer }
        let asset = AVURLAsset(url: url, options: headers.isEmpty ? nil : ["AVURLAssetHTTPHeaderFieldsKey": headers])
        let item = AVPlayerItem(asset: asset)
        player.replaceCurrentItem(with: item)
        if request.startAt > 1 {
            player.seek(to: CMTime(seconds: request.startAt, preferredTimescale: 600))
        }
        player.play()
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
    }

    private func saveProgress() {
        let position = player.currentTime().seconds
        let duration = player.currentItem?.duration.seconds ?? 0
        guard position.isFinite, duration.isFinite else { return }
        model.rememberProgress(id: request.id, title: request.title, position: position, duration: duration, artwork: request.artwork, kind: request.kind.rawValue, url: request.url)
    }
}
