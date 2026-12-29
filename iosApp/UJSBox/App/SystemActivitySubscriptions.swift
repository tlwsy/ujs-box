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
    @State private var latestExamWidgetSnapshot: ExamCountdownWidgetSnapshot?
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
                for await plan in session.academicViewModel.reminderPlan {
                    guard !Task.isCancelled else { return }
                    academicReminderReady = plan.ready
                    session.academicNotifications.receive(plan)
                    syncAcademicWidgetSnapshot(snapshot: latestWidgetSnapshot, ready: plan.ready)
                    syncExamWidgetSnapshot(snapshot: latestExamWidgetSnapshot, ready: plan.ready)
                }
            }
            .task {
                for await snapshot in session.academicViewModel.widgetSnapshot {
                    guard !Task.isCancelled else { return }
                    latestWidgetSnapshot = snapshot
                    syncAcademicWidgetSnapshot(snapshot: snapshot, ready: academicReminderReady)
                }
            }
            .task {
                for await snapshot in session.academicViewModel.examWidgetSnapshot {
                    guard !Task.isCancelled else { return }
                    latestExamWidgetSnapshot = snapshot
                    dashboard.examSnapshot = snapshot
                    syncExamWidgetSnapshot(snapshot: snapshot, ready: academicReminderReady)
                }
            }
            .task {
                for await watchState in session.container.gradeReleaseMonitor.state {
                    guard !Task.isCancelled else { return }
                    GradeWatchBridge.reconcileBackgroundRefresh(state: watchState)
                }
            }
            .task {
                for await watchState in session.container.feedbackReplyMonitor.state {
                    guard !Task.isCancelled else { return }
                    FeedbackWatchBridge.reconcileBackgroundRefresh(state: watchState)
                }
            }
            .task {
                for await plan in session.parcelViewModel.reminderPlan {
                    guard !Task.isCancelled else { return }
                    session.parcelNotifications.receive(plan)
                }
            }
            .task {
                for await snapshot in session.parcelViewModel.widgetSnapshot {
                    guard !Task.isCancelled else { return }
                    syncParcelWidgetSnapshot(snapshot: snapshot)
                }
            }
            .task(id: campusScope) {
                let retainedScope = campusScope
                for await academicState in session.academicViewModel.state {
                    guard !Task.isCancelled, campusScope == retainedScope else { return }
                    if retainedScope != nil {
                        dashboard.academic = academicState
                        if case .content(let content) = onEnum(of: academicState) {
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
            .onChange(of: scenePhase, initial: true) { _, phase in
                session.setFeedbackForegroundActive(phase == .active)
                if phase == .active {
                    session.pangguaiNotifications.retry()
                    session.academicNotifications.retry()
                    session.parcelNotifications.retry()
                    session.academicViewModel.onEvent(event: AcademicUiEventRefreshTimeOutputs.shared)
                    session.academicViewModel.onEvent(event: AcademicUiEventSyncGradeWatchOnForeground.shared)
                    session.feedbackViewModel.onEvent(event: FeedbackUiEventLoadInitial.shared)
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

    private func syncExamWidgetSnapshot(snapshot: ExamCountdownWidgetSnapshot?, ready: Bool) {
        if let snapshot {
            let rawJson = ExamCountdownWidgetSnapshotCodec.shared.encode(snapshot: snapshot)
            if ExamCountdownWidgetBridge.saveSnapshotJson(rawJson) {
                WidgetCenter.shared.reloadTimelines(ofKind: ExamCountdownWidgetBridge.examWidgetKind)
            }
        } else if ready {
            if ExamCountdownWidgetBridge.clearSnapshot() {
                WidgetCenter.shared.reloadTimelines(ofKind: ExamCountdownWidgetBridge.examWidgetKind)
            }
        }
    }

    private func syncParcelWidgetSnapshot(snapshot: ParcelWidgetSnapshot?) {
        guard let snapshot else { return }
        let rawJson = ParcelWidgetSnapshotCodec.shared.encode(snapshot: snapshot)
        if ParcelWidgetBridge.saveSnapshotJson(rawJson) {
            WidgetCenter.shared.reloadTimelines(ofKind: ParcelWidgetBridge.pickupWidgetKind)
        }
    }
}
