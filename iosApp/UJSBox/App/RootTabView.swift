import SwiftUI
import WebKit
@preconcurrency import UJSBoxShared

@MainActor
struct RootTabView: View {
    let tabs: [RootTabRegistration]

    @Environment(UjsSession.self) private var session
    @Environment(\.scenePhase) private var scenePhase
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
    @State private var showDiagnosticsSheet = false
    @State private var showAuthSheet = false
    @State private var hasObservedCacheScope = false
    @State private var previousCacheScope: String?

    init(tabs: [RootTabRegistration] = RootTabRegistration.all) {
        self.tabs = tabs
    }

    var body: some View {
        @Bindable var bindableSession = session
        let context = RootTabContext(
            hub: hubState,
            hasLocalCampusScope: previousCacheScope != nil,
            autoSyncCourse: $autoSyncCourseLiveActivity,
            onLogin: { showAuthSheet = true },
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
        .modifier(DashboardSubscriptions(dashboard: dashboard, covered: showAuthSheet || showDiagnosticsSheet))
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
                    dashboard.latestTodaySummary = nil
                    dashboard.latestAcademicTermLabel = "当前学期"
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
        .sheet(isPresented: $showAuthSheet) {
            CampusAuthSheetView()
                .environment(session)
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

    // A bus screen may be retained in more than one stack, but tracking has a single owner.
    private var busVisible: Bool {
        scenePhase == .active && session.visibleService == .bus && !showDiagnosticsSheet && !showAuthSheet
    }
}
