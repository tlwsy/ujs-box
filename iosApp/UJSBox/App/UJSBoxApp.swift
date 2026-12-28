import SwiftUI
@preconcurrency import UJSBoxShared

@MainActor
private final class ActiveContainerBox {
    weak var session: UjsSession?
    var activeWipeTask: Task<AppFullWipeOutcome, Never>?
}

@main
struct UJSBoxApp: App {
    @UIApplicationDelegateAdaptor(UjsAppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase
    @State private var session: UjsSession?
    @State private var sessionEpoch: Int = 0
    @State private var postWipeWarning: String?
    private let activeContainerBox = ActiveContainerBox()

    init() {
        #if DEBUG && targetEnvironment(simulator)
        let environment = ProcessInfo.processInfo.environment
        if environment["UJSBOX_UI_TEST"] == "1" {
            let uiSession = UjsSession.uiTestSession()
            activeContainerBox.session = uiSession
            _session = State(initialValue: uiSession)
            return
        }
        if environment["XCTestConfigurationFilePath"] != nil {
            _session = State(initialValue: nil)
            return
        }
        #endif
        UjsCrashReporter.shared.install()
        let created = UjsSession()
        activeContainerBox.session = created
        _session = State(initialValue: created)
        let box = activeContainerBox
        GradeWatchBridge.registerBackgroundTask {
            box.session?.container
        }
        FeedbackWatchBridge.registerBackgroundTask {
            box.session?.container
        }
    }

    var body: some Scene {
        WindowGroup {
            if let session {
                RootTabView()
                    .id(sessionEpoch)
                    .environment(session)
                    .onAppear {
                        session.onRequestFullWipe = {
                            await executeFullWipe()
                        }
                    }
                    .onOpenURL { url in
                        session.handleDeepLink(url)
                    }
                    .alert(
                        "部分网页缓存未完全确认清理",
                        isPresented: Binding(
                            get: { postWipeWarning != nil },
                            set: { if !$0 { postWipeWarning = nil } }
                        ),
                        presenting: postWipeWarning
                    ) { _ in
                        Button("知道了", role: .cancel) {
                            postWipeWarning = nil
                        }
                    } message: { warning in
                        Text(warning)
                    }
            } else {
                Color.clear
            }
        }
        .onChange(of: scenePhase) { _, newPhase in
            guard let session else { return }
            if newPhase == .active {
                PangguaiAlipayBridge.shared.handleSceneDidBecomeActive()
                session.checkUpdateOnLaunchIfDue()
            } else if newPhase == .background {
                // Keep shared container intact for active sessions.
            }
        }
    }

    @MainActor
    private func executeFullWipe() async -> AppFullWipeOutcome {
        if let existing = activeContainerBox.activeWipeTask {
            return await existing.value
        }
        let targetSession = session
        let box = activeContainerBox
        let task = Task<AppFullWipeOutcome, Never> { @MainActor in
            defer { box.activeWipeTask = nil }
            guard let targetSession else {
                return .failed("当前会话未就绪，请重试。")
            }
            let result: AppDataWipeResult
            do {
                result = try await targetSession.container.wipeAllLocalData()
            } catch {
                return .failed("清除本地数据失败，请重试。")
            }
            switch onEnum(of: result) {
            case .success:
                let warning = await targetSession.clearPlatformDataAfterWipe()
                let fresh = UjsSession()
                fresh.onRequestFullWipe = {
                    await executeFullWipe()
                }
                box.session = fresh
                session = fresh
                sessionEpoch += 1
                postWipeWarning = warning
                targetSession.shutdown()
                return .success
            case .blockedByUnsettledWater(let blocked):
                return .blockedByUnsettledWater(blocked.message)
            case .failed(let failed):
                return .failed(failed.message)
            }
        }
        activeContainerBox.activeWipeTask = task
        return await task.value
    }
}
