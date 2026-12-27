import SwiftUI
@preconcurrency import UJSBoxShared

struct RootTabStack: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    let registration: RootTabRegistration
    let context: RootTabContext
    let busVisible: Bool
    @Binding var diagnosticsEntryEnabled: Bool
    @Binding var showDiagnosticsSheet: Bool
    @Binding var showAuthSheet: Bool

    var body: some View {
        let tab = registration.id
        NavigationStack(path: Binding(
            get: { session.paths[tab] ?? [] },
            set: { next in
                let previous = session.paths[tab] ?? []
                if previous.contains(.card) && !next.contains(.card) {
                    session.cleanupCardSession()
                }
                if previous.contains(.bath) && !next.contains(.bath) {
                    session.bathViewModel.onEvent(event: BathUiEventCancelDryerCode.shared)
                }
                if previous.contains(.feedback) && !next.contains(.feedback) {
                    session.feedbackViewModel.onEvent(event: FeedbackUiEventCloseDetail.shared)
                }
                session.paths[tab] = next
            }
        )) {
            registration.content(context)
                .navigationTitle(registration.title)
                .toolbar {
                    authToolbarItem
                    if registration.showsDiagnostics { diagnosticsToolbarItem }
                }
                .navigationDestination(for: UjsSession.ServiceRoute.self) { route in
                    destination(route, in: tab)
                }
        }
    }

    @ViewBuilder
    private func destination(_ route: UjsSession.ServiceRoute, in tab: UjsSession.AppTab) -> some View {
        switch route {
        case .mail:
            MailView(model: session.mailViewModel, onLogin: { showAuthSheet = true })
                .id(dashboard.activeScope)
        case .volunteer:
            VolunteerView(model: session.volunteerViewModel, onLogin: { showAuthSheet = true })
                .id(dashboard.activeScope)
        case .water, .laundry:
            LifeTabView(tab: tab, route: route)
                .navigationTitle(route == .water ? "趣智饮水" : "胖乖洗衣")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { diagnosticsToolbarItem }
        case .bath:
            BathView(model: session.bathViewModel, onOpenQuzhiWater: {
                session.paths[tab] = [.water]
            })
            .toolbar { diagnosticsToolbarItem }
        case .card:
            CardView(model: session.cardViewModel, onLogin: { showAuthSheet = true })
                .id(dashboard.activeScope)
        case .bus:
            BusTabView(isActive: busVisible && session.selectedTab == tab)
                .navigationTitle("实时公交")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { diagnosticsToolbarItem }
        case .study:
            StudyHubView(onLogin: { showAuthSheet = true })
                .navigationTitle("去哪自习")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { diagnosticsToolbarItem }
        case .parcel:
            ParcelView(model: session.parcelViewModel)
                .toolbar { diagnosticsToolbarItem }
        case .feedback:
            FeedbackView(model: session.feedbackViewModel)
        }
    }

    @ToolbarContentBuilder
    private var authToolbarItem: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button("校内账号", systemImage: "person") {
                guard !showDiagnosticsSheet else { return }
                showAuthSheet = true
            }
            .simultaneousGesture(
                LongPressGesture(minimumDuration: 2.0).onEnded { _ in
                    if !diagnosticsEntryEnabled {
                        diagnosticsEntryEnabled = true
                        showDiagnosticsSheet = true
                    }
                }
            )
        }
    }

    @ToolbarContentBuilder
    private var diagnosticsToolbarItem: some ToolbarContent {
        if diagnosticsEntryEnabled {
            ToolbarItem(placement: .topBarTrailing) {
                Button(DiagnosticsSheetView.title, systemImage: DiagnosticsSheetView.symbol) {
                    showDiagnosticsSheet = true
                }
            }
        }
    }
}
