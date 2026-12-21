import SwiftUI

@main
struct UJSBoxApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @State private var session = UjsSession()

    var body: some Scene {
        WindowGroup {
            RootTabView()
                .environment(session)
                .onOpenURL { url in
                    session.handleDeepLink(url)
                }
        }
        .onChange(of: scenePhase) { _, newPhase in
            if newPhase == .active {
                PangguaiAlipayBridge.shared.handleSceneDidBecomeActive()
            } else if newPhase == .background {
                // Keep shared container intact for active sessions; Phase 3 will persist snapshots.
            }
        }
    }
}
