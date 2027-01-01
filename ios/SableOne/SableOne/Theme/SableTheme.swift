import SwiftUI

enum SableTheme {
    static let accent = Color(red: 0.36, green: 0.78, blue: 0.96)
    static let bg = Color(red: 0.04, green: 0.09, blue: 0.14)
    static let card = Color.white.opacity(0.07)
    static let muted = Color(red: 0.72, green: 0.80, blue: 0.88)
    static let live = Color(red: 0.90, green: 0.28, blue: 0.30)
    static let record = Color(red: 1.00, green: 0.35, blue: 0.37)
}

struct SableBackground: View {
    var body: some View {
        LinearGradient(
            colors: [
                Color(red: 0.09, green: 0.20, blue: 0.33),
                SableTheme.bg,
                Color.black,
            ],
            startPoint: .top,
            endPoint: .bottom
        )
        .ignoresSafeArea()
    }
}

struct PosterArt: View {
    var url: String?
    var title: String
    var width: CGFloat = 54
    var height: CGFloat = 54

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 10).fill(SableTheme.card)
            if let url, let parsed = URL(string: url) {
                AsyncImage(url: parsed) { phase in
                    switch phase {
                    case .success(let image):
                        image.resizable().scaledToFill()
                    default:
                        initials
                    }
                }
            } else {
                initials
            }
        }
        .frame(width: width, height: height)
        .clipShape(RoundedRectangle(cornerRadius: 10))
    }

    private var initials: some View {
        Text(ChannelNames.initials(title))
            .font(.caption.weight(.bold))
            .foregroundStyle(SableTheme.accent)
    }
}
