import AVFoundation
import AVKit
import SwiftUI

struct PlayerScreen: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let request: PlayRequest
    @State private var player = AVPlayer()
    @State private var showChrome = true
    @State private var statusText = ""

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            VideoPlayer(player: player)
                .ignoresSafeArea()
            VStack {
                HStack {
                    Button(action: close) {
                        Image(systemName: "xmark")
                            .font(.headline)
                            .padding(12)
                            .background(.black.opacity(0.45), in: Circle())
                    }
                    .accessibilityLabel("Close")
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
                        .accessibilityLabel("Go Up")
                        Button { model.playAdjacent(delta: 1) } label: {
                            Image(systemName: "chevron.down")
                                .padding(12)
                                .background(.black.opacity(0.45), in: Circle())
                        }
                        .accessibilityLabel("Go Down")
                    }
                }
                .foregroundStyle(.white)
                .padding()
                Spacer()
                if !statusText.isEmpty {
                    Text(statusText)
                        .font(.footnote.weight(.semibold))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(.black.opacity(0.55), in: Capsule())
                        .foregroundStyle(.white)
                        .padding(.bottom, 28)
                }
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
        .task(id: request.id) {
            while !Task.isCancelled {
                refreshStatus()
                try? await Task.sleep(nanoseconds: 500_000_000)
            }
        }
    }

    private func start() {
        guard let url = URL(string: request.url) else {
            statusText = "This stream address is not valid."
            return
        }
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
        statusText = "Starting…"
    }

    private func refreshStatus() {
        guard let item = player.currentItem else { return }
        if let error = item.error {
            statusText = error.localizedDescription
            return
        }
        if item.status == .failed {
            statusText = "This stream could not be played."
            return
        }
        if player.currentTime().seconds > 0.25 {
            statusText = ""
        } else if item.status == .readyToPlay {
            statusText = "Buffering…"
        }
    }

    private func close() {
        saveProgress()
        player.pause()
        model.player = nil
        dismiss()
    }

    private func saveProgress() {
        let position = player.currentTime().seconds
        let duration = player.currentItem?.duration.seconds ?? 0
        guard position.isFinite, duration.isFinite else { return }
        model.rememberProgress(id: request.id, title: request.title, position: position, duration: duration, artwork: request.artwork, kind: request.kind.rawValue, url: request.url)
    }
}
