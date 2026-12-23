import SwiftUI
import WidgetKit
@preconcurrency import UJSBoxShared

struct SystemActivitySubscriptions: ViewModifier {
    @Environment(UjsSession.self) private var session
    @Environment(\.scenePhase) private var scenePhase
    let dashboard: DashboardSnapshot
    // Long-lived tasks must read current preferences and ownership after a scope change.
    @Binding var autoSyncCourseLiveActivity: Bool
    @Binding var campusScope: String?
    @State private var latestWidgetSnapshot: TimetableWidgetSnapshot?
    @State private var academicReminderReady = false

    func body(content: Content) -> some View {
        content
            .task {
                session.liveActivities.refreshTrackedIdsFromSystem()
                for await waterState in session.quzhiViewModel.state {
                    guard !Task.isCancelled else { return }
                    dashboard.water = waterState
                    session.liveActivities.syncWaterState(waterState)
                }
            }
            .task {
                for await plan in session.pangguaiViewModel.reminderPlan {
                    guard !Task.isCancelled else { return }
                    session.pangguaiNotifications.receive(plan)
                }
            }
            .task {
                guard !session.isFixtureSession else { return }
                for await plan in session.libraryViewModel.reminderPlan {
                    guard !Task.isCancelled else { return }
                    session.libraryNotifications.receive(plan)
                }
            }
            .task {
                for await plan in session.academicViewModel.reminderPlan {
                    guard !Task.isCancelled else { return }
                    academicReminderReady = plan.ready
                    session.academicNotifications.receive(plan)
                    syncAcademicWidgetSnapshot(snapshot: latestWidgetSnapshot, ready: plan.ready)
                }
            }
            .task {
                for await snapshot in session.academicViewModel.widgetSnapshot {
                    guard !Task.isCancelled else { return }
                    latestWidgetSnapshot = snapshot
                    syncAcademicWidgetSnapshot(snapshot: snapshot, ready: academicReminderReady)
                }
            }
            .task(id: dashboard.activeScope) {
                let owner = dashboard.activeScope
                for await academicState in session.academicViewModel.state {
                    guard !Task.isCancelled, dashboard.activeScope == owner else { return }
                    if owner != nil { dashboard.academic = academicState }
                    if campusScope != nil, case .content(let content) = onEnum(of: academicState) {
                        let termLabel = content.termLabel.isEmpty ? "当前学期" : content.termLabel
                        dashboard.latestTodaySummary = content.todaySummary
                        dashboard.latestAcademicTermLabel = termLabel
                        session.liveActivities.autoSyncTodayCourse(
                            summary: content.todaySummary,
                            semesterLabel: termLabel,
                            autoSyncEnabled: autoSyncCourseLiveActivity
                        )
                    }
                }
            }
            .onChange(of: autoSyncCourseLiveActivity) { _, enabled in
                if enabled {
                    session.liveActivities.autoSyncTodayCourse(
                        summary: dashboard.latestTodaySummary,
                        semesterLabel: dashboard.latestAcademicTermLabel,
                        autoSyncEnabled: true
                    )
                }
            }
            .onChange(of: scenePhase) { _, phase in
                if phase == .active {
                    session.pangguaiNotifications.retry()
                    session.academicNotifications.retry()
                    if !session.isFixtureSession {
                        session.libraryViewModel.onEvent(event: LibraryUiEventRefreshReminderPlan.shared)
                        session.libraryNotifications.retry()
                    }
                    session.academicViewModel.onEvent(event: AcademicUiEventRefreshTimeOutputs.shared)
                    session.liveActivities.refreshTrackedIdsFromSystem()
                    if autoSyncCourseLiveActivity {
                        session.liveActivities.autoSyncTodayCourse(
                            summary: dashboard.latestTodaySummary,
                            semesterLabel: dashboard.latestAcademicTermLabel,
                            autoSyncEnabled: true
                        )
                    }
                }
            }
    }

    private func syncAcademicWidgetSnapshot(snapshot: TimetableWidgetSnapshot?, ready: Bool) {
        if let snapshot {
            let rawJson = TimetableWidgetSnapshotCodec.shared.encode(snapshot: snapshot)
            if TimetableWidgetBridge.saveSnapshotJson(rawJson) {
                WidgetCenter.shared.reloadTimelines(ofKind: TimetableWidgetBridge.todayWidgetKind)
                WidgetCenter.shared.reloadTimelines(ofKind: TimetableWidgetBridge.weekWidgetKind)
            }
        } else if ready {
            if TimetableWidgetBridge.clearSnapshot() {
                WidgetCenter.shared.reloadTimelines(ofKind: TimetableWidgetBridge.todayWidgetKind)
                WidgetCenter.shared.reloadTimelines(ofKind: TimetableWidgetBridge.weekWidgetKind)
            }
        }
    }
}
