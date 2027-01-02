import SwiftUI

@main
struct SableOneApp: App {
    @StateObject private var model = AppModel()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .preferredColorScheme(.dark)
                .task {
                    if model.hasSources {
                        await model.refreshAll()
                    }
                }
        }
    }
}
