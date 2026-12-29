import SwiftUI
@preconcurrency import UJSBoxShared

@MainActor
struct RootTabContext {
    let hub: CampusHubState?
    let uxPrefs: AppUxPreferencesState
    let updateState: AppUpdateUiState?
    let hasLocalCampusScope: Bool
    let autoSyncCourse: Binding<Bool>
    let onLogin: () -> Void
    let onTriggerAutoLogin: () -> Void
    let onDiagnostics: (() -> Void)?
}

/// Keep each entry's identity, deep links, and view assembly together.
/// NavigationStack stays outside the type-erased tab content and is keyed by the stable ID.
@MainActor
struct RootTabRegistration: Identifiable {
    nonisolated let id: UjsSession.AppTab
    let title: String
    let symbol: String
    var aliases: [String] = []
    var showsDiagnostics: Bool = true
    var onOpen: @MainActor (UjsSession, UjsSession.ServiceRoute?) -> Void = { _, _ in }
    let content: @MainActor (RootTabContext) -> AnyView

    static let all: [Self] = [
        Self(id: .today, title: "今日", symbol: "sun.max") { context in
            AnyView(TodayDashboardView(
                hub: context.hub,
                uxPrefs: context.uxPrefs,
                hasLocalCampusScope: context.hasLocalCampusScope,
                onLogin: context.onLogin,
                onTriggerAutoLogin: context.onTriggerAutoLogin
            ))
        },
        Self(
            id: .academic, title: "课表", symbol: "calendar", aliases: ["schedule"],
            onOpen: { session, _ in
                session.academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: .timetable))
            }
        ) { context in
            AnyView(AcademicTabView(
                hasLocalCampusScope: context.hasLocalCampusScope,
                onOpenAuthSheet: context.onLogin
            ))
        },
        Self(
            id: .services, title: "服务", symbol: "square.grid.2x2", aliases: ["portal"],
            onOpen: { session, route in
                if route == nil { session.campusHubViewModel.search(query: "") }
            }
        ) { context in
            AnyView(ServicesHubView(hub: context.hub, onLogin: context.onLogin))
        },
        Self(id: .me, title: "我的", symbol: "person.crop.circle", showsDiagnostics: false) { context in
            AnyView(MeView(
                hub: context.hub,
                uxPrefs: context.uxPrefs,
                updateState: context.updateState,
                autoSyncCourse: context.autoSyncCourse,
                onLogin: context.onLogin,
                onTriggerAutoLogin: context.onTriggerAutoLogin,
                onDiagnostics: context.onDiagnostics
            ))
        }
    ]

    static func resolve(host: String, in tabs: [Self] = all) -> UjsSession.AppTab? {
        tabs.first { $0.id.key == host || $0.aliases.contains(host) }?.id
    }
}
