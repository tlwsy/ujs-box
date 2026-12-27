import SwiftUI

@main
struct UJSBoxApp: App {
    @UIApplicationDelegateAdaptor(UjsAppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase
    @State private var session: UjsSession?

    init() {
        #if DEBUG && targetEnvironment(simulator)
        let environment = ProcessInfo.processInfo.environment
        if environment["UJSBOX_UI_TEST"] == "1" {
            _session = State(initialValue: UjsSession.uiTestSession())
            return
        }
        if environment["XCTestConfigurationFilePath"] != nil {
            _session = State(initialValue: nil)
            return
        }
        #endif
        UjsCrashReporter.shared.install()
        let created = UjsSession()
        _session = State(initialValue: created)
        GradeWatchBridge.registerBackgroundTask { [weak created] in
            created?.container
        }
        FeedbackWatchBridge.registerBackgroundTask { [weak created] in
            created?.container
        }
    }

    var body: some Scene {
        WindowGroup {
            if let session {
                RootTabView()
                    .environment(session)
                    .onOpenURL { url in
                        session.handleDeepLink(url)
                    }
            } else {
                Color.clear
            }
        }
        .onChange(of: scenePhase) { _, newPhase in
            guard session != nil else { return }
            if newPhase == .active {
                PangguaiAlipayBridge.shared.handleSceneDidBecomeActive()
            } else if newPhase == .background {
                // Keep shared container intact for active sessions; Phase 3 will persist snapshots.
            }
        }
    }
}
