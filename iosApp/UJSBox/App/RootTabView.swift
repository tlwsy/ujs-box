import SwiftUI
import WebKit
@preconcurrency import UJSBoxShared

@MainActor
struct RootTabView: View {
    let tabs: [RootTabRegistration]

    @Environment(UjsSession.self) private var session
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.openURL) private var openURL
    #if DEBUG
    @AppStorage("ujs_developer_mode_enabled") private var diagnosticsEntryEnabled = true
    #else
    @AppStorage("ujs_diagnostics_entry_enabled") private var diagnosticsEntryEnabled = false
    #endif
    @AppStorage("ujs_academic_auto_live_activity") private var autoSyncCourseLiveActivity = false
    @State private var dashboard = DashboardSnapshot()
    @State private var authenticated = false
    @State private var offlineAccess = false
    @State private var privateScope: String?
    @State private var hubState: CampusHubState?
    @State private var updateState: AppUpdateUiState?
    @State private var uxPrefsState: AppUxPreferencesState = AppUxPreferencesState(
        onboardingDismissed: false,
        appearanceMode: .system,
        dndEnabled: false,
        dndStartHour: 23,
        dndEndHour: 7,
        preferenceError: false
    )
    @State private var showDiagnosticsSheet = false
    @State private var showAuthSheet = false
    @State private var promptDismissedForSession = false
    @State private var lastAutoOpenedChallengeKey: String?
    @State private var scanPresentation: ScanPresentation?
    @State private var pendingScannedRaw: String?
    @State private var pendingTimetableImportTask: Task<Void, Never>?
    @State private var alertCrash: CrashReport?
    @State private var inspectedCrash: CrashReport?
    @State private var hasObservedCacheScope = false
    @State private var previousCacheScope: String?

    init(tabs: [RootTabRegistration] = RootTabRegistration.all) {
        self.tabs = tabs
    }

    var body: some View {
        @Bindable var bindableSession = session
        let context = RootTabContext(
            hub: hubState,
            uxPrefs: uxPrefsState,
            updateState: updateState,
            hasLocalCampusScope: previousCacheScope != nil,
            autoSyncCourse: $autoSyncCourseLiveActivity,
            onLogin: { showAuthSheet = true },
            onTriggerAutoLogin: { triggerAutoLoginOrOpenChallenge() },
            onDiagnostics: diagnosticsEntryEnabled ? { showDiagnosticsSheet = true } : nil
        )
        TabView(selection: $bindableSession.selectedTab) {
            ForEach(tabs) { registration in
                RootTabStack(
                    registration: registration,
                    context: context,
                    busVisible: busVisible,
                    diagnosticsEntryEnabled: $diagnosticsEntryEnabled,
                    showDiagnosticsSheet: $showDiagnosticsSheet,
                    showAuthSheet: $showAuthSheet
                )
                .tabItem { Label(registration.title, systemImage: registration.symbol) }
                .badge(registration.id == .me && updateState?.hasUnreadUpdateBadge == true ? "新" : nil)
                .tag(registration.id)
            }
        }
        .onChange(of: tabs.map(\.id), initial: true) { _, _ in
            syncRegisteredTabs()
        }
        .modifier(SystemActivitySubscriptions(
            dashboard: dashboard,
            autoSyncCourseLiveActivity: $autoSyncCourseLiveActivity,
            campusScope: $previousCacheScope
        ))
        .modifier(PortalPresenter())
        .modifier(DashboardSubscriptions(dashboard: dashboard, covered: showAuthSheet || showDiagnosticsSheet || session.showUnifiedScanner))
        .task {
            for await state in session.container.campusSessionClient.sessionState {
                guard !Task.isCancelled else { return }
                if case .authenticated = onEnum(of: state) {
                    authenticated = true
                } else {
                    authenticated = false
                }
                updateDashboardAccess()
            }
        }
        .task {
            // A web login may replace the private inbox while retaining the timetable profile.
            for await owner in session.container.campusAuthRepository.privateCacheScope {
                guard !Task.isCancelled else { return }
                privateScope = owner
                updateDashboardAccess()
            }
        }
        .task {
            for await value in session.container.campusSessionClient.offlineAccess {
                guard !Task.isCancelled else { return }
                // SKIE can bridge a Boolean flow element as KotlinBoolean (NSNumber) or Swift Bool.
                offlineAccess = ((value as Any) as? NSNumber)?.boolValue == true
                updateDashboardAccess()
            }
        }
        .task {
            for await next in session.campusHubViewModel.state {
                guard !Task.isCancelled else { return }
                hubState = next
            }
        }
        .task {
            for await next in session.appUxPreferencesViewModel.state {
                guard !Task.isCancelled else { return }
                uxPrefsState = next
            }
        }
        .task {
            for await next in session.appUpdateViewModel.state {
                guard !Task.isCancelled else { return }
                updateState = next
            }
        }
        .preferredColorScheme(uxPrefsState.appearanceMode.preferredColorScheme)
        .onChange(of: busVisible, initial: true) { _, visible in
            session.busViewModel.onEvent(event: BusUiEventSetTrackingVisible(visible: visible))
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            session.campusAuthViewModel.setForeground(active: phase == .active)
        }
        .onChange(of: session.pendingReauthFromDeepLink, initial: true) { _, needsReauth in
            if needsReauth {
                session.pendingReauthFromDeepLink = false
                showAuthSheet = true
            }
        }
        .onDisappear {
            pendingTimetableImportTask?.cancel()
            pendingTimetableImportTask = nil
            session.busViewModel.onEvent(event: BusUiEventSetTrackingVisible(visible: false))
            session.campusAuthViewModel.setForeground(active: false)
        }
        .task {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
        }
        .task {
            for await nextScope in session.container.campusSessionClient.cacheScope {
                guard !Task.isCancelled else { return }
                let scopeChanged = hasObservedCacheScope && previousCacheScope != nextScope
                let signedOutAtLaunch = !hasObservedCacheScope && nextScope == nil
                hasObservedCacheScope = true
                previousCacheScope = nextScope
                updateDashboardAccess()
                if scopeChanged || signedOutAtLaunch {
                    dashboard.clearLocalCampusSchedule()
                    session.liveActivities.endAllCourseAndExamActivities()
                    GradeWatchBridge.clearDeliveredNotifications()
                    session.portalViewModel.onEvent(event: PortalUiEventDismissLaunchPlan.shared)
                    await WKWebsiteDataStore.default().removeData(
                        ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
                        modifiedSince: .distantPast
                    )
                }
            }
        }
        .onChange(of: session.showUnifiedScanner) { _, presented in
            if presented {
                pendingScannedRaw = nil
            }
        }
        .fullScreenCover(
            isPresented: $bindableSession.showUnifiedScanner,
            onDismiss: {
                if let raw = pendingScannedRaw {
                    pendingScannedRaw = nil
                    ScanCoordinator.dispatch(
                        rawContent: raw,
                        session: session,
                        onPresent: { scanPresentation = $0 }
                    )
                }
            }
        ) {
            UjsQrScannerSheetView(title: "扫一扫") { rawContent in
                guard session.showUnifiedScanner else { return }
                pendingScannedRaw = rawContent
            }
        }
        .sheet(item: $scanPresentation) { presentation in
            switch presentation {
            case .unknown(let item):
                ScanUnknownSheetView(item: item) {
                    session.openUnifiedScanner()
                }
            case .timetable(let item):
                ScanTimetableImportSheetView(
                    item: item,
                    requiresLogin: previousCacheScope == nil,
                    onLogin: {
                        showAuthSheet = true
                    },
                    onImport: { nicknameOverride in
                        session.open(.academic)
                        scheduleTimetableImport(shareCode: item.rawContent, nicknameOverride: nicknameOverride)
                    }
                )
            }
        }
        .onChange(of: dashboard.autoLogin.shouldPromptSetup) { _, shouldPrompt in
            if !shouldPrompt {
                promptDismissedForSession = false
            }
        }
        .onChange(of: CampusAutoLoginPresentation.interactiveChallengeKey(from: dashboard.authState)) { _, nextKey in
            handleInteractiveChallengeAutoOpen(challengeKey: nextKey)
        }
        .onChange(of: rootAutoLoginModal != nil) { _, showingPrompt in
            if !showingPrompt {
                handleInteractiveChallengeAutoOpen(
                    challengeKey: CampusAutoLoginPresentation.interactiveChallengeKey(from: dashboard.authState)
                )
            }
        }
        .sheet(
            isPresented: $showAuthSheet,
            onDismiss: {
                session.campusAuthViewModel.clearPendingLoginRetry()
            }
        ) {
            CampusAuthSheetView(promptDismissedForSession: $promptDismissedForSession)
                .environment(session)
        }
        .sheet(item: rootAutoLoginModalBinding) { modal in
            rootAutoLoginModalSheet(modal)
        }
        .sheet(item: inspectedCrashBinding) { item in
            CrashReportDetailSheetView(report: item.report)
        }
        .onChange(of: UjsCrashReporter.shared.unacknowledgedCrash?.id, initial: true) { _, _ in
            if alertCrash == nil, inspectedCrash == nil, let pending = UjsCrashReporter.shared.unacknowledgedCrash {
                alertCrash = pending
            }
        }
        .alert(
            "上次运行发生异常退出",
            isPresented: alertCrashPresentedBinding,
            presenting: alertCrash
        ) { crash in
            crashAlertActions(for: crash)
        } message: { crash in
            Text("已捕获脱敏崩溃信息（\(crash.title)），不含学号、密码、Cookie 或支付串。你也可以随时在「运行诊断」中查看。")
        }
        #if DEBUG
        .sheet(isPresented: $showDiagnosticsSheet, onDismiss: {
            session.busViewModel.onEvent(event: BusUiEventClearCatalogFeedback.shared)
        }) {
            DiagnosticsSheetView(
                entryEnabled: $diagnosticsEntryEnabled,
                onOpenAuthSheet: {
                    showDiagnosticsSheet = false
                    showAuthSheet = true
                }
            )
            .environment(session)
        }
        #else
        .sheet(isPresented: $showDiagnosticsSheet) {
            DiagnosticsSheetView(entryEnabled: $diagnosticsEntryEnabled)
                .environment(session)
        }
        #endif
    }

    private func scheduleTimetableImport(shareCode: String, nicknameOverride: String?) {
        pendingTimetableImportTask?.cancel()
        let vm = session.academicViewModel
        pendingTimetableImportTask = Task { @MainActor in
            let deadline = Date().addingTimeInterval(4.0)
            while !Task.isCancelled && Date() < deadline {
                if case .loading = onEnum(of: vm.state.value) {
                    try? await Task.sleep(for: .milliseconds(100))
                } else {
                    break
                }
            }
            guard !Task.isCancelled else { return }
            vm.onEvent(event: AcademicUiEventImportFriendTimetable(
                shareCode: shareCode,
                nicknameOverride: nicknameOverride
            ))
        }
    }

    private func syncRegisteredTabs() {
        session.registeredTabs = tabs
        if !tabs.contains(where: { $0.id == session.selectedTab }), let first = tabs.first?.id {
            session.selectedTab = first
        }
    }

    private func updateDashboardAccess() {
        let scope = (authenticated || offlineAccess) && previousCacheScope != nil ? privateScope : nil
        dashboard.setCampusScope(scope, offline: offlineAccess)
    }

    private var rootAutoLoginModal: CampusAutoLoginModal? {
        guard !showAuthSheet,
              !showDiagnosticsSheet,
              !session.showUnifiedScanner,
              scanPresentation == nil,
              alertCrash == nil,
              inspectedCrash == nil else {
            return nil
        }
        return CampusAutoLoginPresentation.activeModal(
            authState: dashboard.authState,
            autoLogin: dashboard.autoLogin,
            promptDismissedForSession: promptDismissedForSession
        )
    }

    private func triggerAutoLoginOrOpenChallenge() {
        lastAutoOpenedChallengeKey = nil
        if let existingKey = CampusAutoLoginPresentation.interactiveChallengeKey(from: dashboard.authState) {
            lastAutoOpenedChallengeKey = existingKey
            showAuthSheet = true
        } else {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventTriggerAutoLogin.shared)
        }
    }

    private func handleInteractiveChallengeAutoOpen(challengeKey: String?) {
        guard let challengeKey else {
            lastAutoOpenedChallengeKey = nil
            return
        }
        guard rootAutoLoginModal == nil, challengeKey != lastAutoOpenedChallengeKey else { return }
        lastAutoOpenedChallengeKey = challengeKey
        showAuthSheet = true
    }

    private var rootAutoLoginModalBinding: Binding<CampusAutoLoginModal?> {
        Binding<CampusAutoLoginModal?>(
            get: { rootAutoLoginModal },
            set: { _ in }
        )
    }

    private var inspectedCrashBinding: Binding<CrashReportSheetItem?> {
        Binding<CrashReportSheetItem?>(
            get: { inspectedCrash.map(CrashReportSheetItem.init) },
            set: { if $0 == nil { inspectedCrash = nil } }
        )
    }

    private var alertCrashPresentedBinding: Binding<Bool> {
        Binding<Bool>(
            get: { alertCrash != nil },
            set: { presented in
                if !presented, let current = alertCrash {
                    alertCrash = nil
                    UjsCrashReporter.shared.acknowledge(current)
                }
            }
        )
    }

    private var isDashboardAuthenticated: Bool {
        guard let state = dashboard.authState else { return false }
        if case .authenticated = onEnum(of: state) { return true }
        return false
    }

    @ViewBuilder
    private func rootAutoLoginModalSheet(_ modal: CampusAutoLoginModal) -> some View {
        switch modal {
        case .pendingSave(let item):
            CampusPendingCredentialSaveSheet(
                item: item,
                isBusy: dashboard.autoLogin.isAutoLoggingIn,
                onConfirm: { promptId, enableAutoLogin in
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventConfirmPendingAutoLoginSave(
                            promptId: promptId,
                            enableAutoLogin: enableAutoLogin
                        )
                    )
                },
                onDiscard: { promptId in
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventDiscardPendingAutoLoginSave(promptId: promptId)
                    )
                }
            )
        case .manualSetup:
            CampusAutoLoginPromptSheet(
                prefillStudentId: CampusAutoLoginPresentation.prefillStudentId(from: dashboard.authState),
                isAuthenticated: isDashboardAuthenticated,
                isBusy: dashboard.autoLogin.isAutoLoggingIn,
                authError: CampusAutoLoginPresentation.authError(from: dashboard.authState),
                onSaveCredentials: { studentId, password, enableAutoLogin, triggerLoginIfNeeded in
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventSaveAutoLoginCredentials(
                            studentId: studentId,
                            password: password,
                            enableAutoLogin: enableAutoLogin,
                            triggerLoginIfNeeded: triggerLoginIfNeeded
                        )
                    )
                },
                onDismissPrompt: {
                    promptDismissedForSession = true
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDismissAutoLoginPrompt.shared)
                }
            )
        }
    }

    @ViewBuilder
    private func crashAlertActions(for crash: CrashReport) -> some View {
        Button("查看崩溃报告") {
            alertCrash = nil
            UjsCrashReporter.shared.acknowledge(crash)
            inspectedCrash = crash
        }
        if let issueURL = UjsCrashReporter.shared.githubIssueURL(for: crash) {
            Button("提交 GitHub Issue") {
                alertCrash = nil
                UjsCrashReporter.shared.acknowledge(crash)
                openURL(issueURL)
            }
        }
        Button("稍后再看", role: .cancel) {
            alertCrash = nil
            UjsCrashReporter.shared.acknowledge(crash)
        }
    }

    // A bus screen may be retained in more than one stack, but tracking has a single owner.
    private var busVisible: Bool {
        scenePhase == .active && session.visibleService == .bus && !showDiagnosticsSheet && !showAuthSheet
    }
}
