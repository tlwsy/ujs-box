import BackgroundTasks
import Foundation
import UserNotifications
@preconcurrency import UJSBoxShared

let gradeWatchNotificationPrefix = "com.ujsbox.app.gradewatch."

/// BackgroundTasks (`BGAppRefreshTask`) & local notification bridge for grade-release alerts.
/// Delegates diffing, privacy formatting, throttling, and session-expiry state to KMP `GradeReleaseMonitor`.
@MainActor
enum GradeWatchBridge {
    static let refreshTaskIdentifier = "com.ujsbox.app.grade-watch"
    private static var registered = false
    private static var containerProvider: (@MainActor () -> AppContainer?)?
    private static var scheduledActive = false
    private static var scheduledIntervalMinutes: Int?

    static func registerBackgroundTask(containerProvider: @escaping @MainActor () -> AppContainer?) {
        self.containerProvider = containerProvider
        guard !registered else { return }
        registered = true
        BGTaskScheduler.shared.register(forTaskWithIdentifier: refreshTaskIdentifier, using: nil) { task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            Task { @MainActor in
                await handleBackgroundRefresh(task: refreshTask)
            }
        }
    }

    static func reconcileBackgroundRefresh(state: GradeWatchUiState, forceResubmit: Bool = false) {
        guard state.ready else { return }
        guard state.shouldRunBackgroundChecks else {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: refreshTaskIdentifier)
            scheduledActive = false
            scheduledIntervalMinutes = nil
            return
        }
        let intervalMinutes = max(30, min(360, Int(state.recommendedIntervalMinutes)))
        if !forceResubmit, scheduledActive, scheduledIntervalMinutes == intervalMinutes {
            return
        }
        let request = BGAppRefreshTaskRequest(identifier: refreshTaskIdentifier)
        request.earliestBeginDate = Date(timeIntervalSinceNow: TimeInterval(intervalMinutes * 60))
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: refreshTaskIdentifier)
        do {
            try BGTaskScheduler.shared.submit(request)
            scheduledActive = true
            scheduledIntervalMinutes = intervalMinutes
        } catch {
            scheduledActive = false
            scheduledIntervalMinutes = nil
        }
    }

    private static func submitDeferredQuietHourRefresh(endHour: Int) {
        let now = Date()
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current
        let clampedEnd = max(0, min(23, endHour))
        let components = DateComponents(hour: clampedEnd, minute: 5)
        let candidate = calendar.nextDate(
            after: now,
            matching: components,
            matchingPolicy: .nextTime
        ) ?? now.addingTimeInterval(30 * 60)
        let earliest = max(now.addingTimeInterval(30 * 60), candidate)
        let request = BGAppRefreshTaskRequest(identifier: refreshTaskIdentifier)
        request.earliestBeginDate = earliest
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: refreshTaskIdentifier)
        do {
            try BGTaskScheduler.shared.submit(request)
            scheduledActive = true
            scheduledIntervalMinutes = nil
        } catch {
            scheduledActive = false
            scheduledIntervalMinutes = nil
        }
    }

    static func clearDeliveredNotifications() {
        Task {
            let center = UNUserNotificationCenter.current()
            let delivered = await center.deliveredNotifications()
            let ids = delivered
                .map(\.request.identifier)
                .filter { $0.hasPrefix(gradeWatchNotificationPrefix) }
            if !ids.isEmpty {
                center.removeDeliveredNotifications(withIdentifiers: ids)
            }
        }
    }

    private static func handleBackgroundRefresh(task: BGAppRefreshTask) async {
        guard let container = containerProvider?() else {
            task.setTaskCompleted(success: false)
            return
        }

        let work = Task { () -> Bool in
            var calendar = Calendar(identifier: .gregorian)
            calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current
            let currentHour = Int32(calendar.component(.hour, from: Date()))
            let uxPrefs = container.readAppUxPreferences()
            if uxPrefs.isQuietHour(hourOfDay: currentHour) {
                let monitorState = container.gradeReleaseMonitor.state.value
                if monitorState.ready {
                    reconcileBackgroundRefresh(state: monitorState, forceResubmit: true)
                } else {
                    submitDeferredQuietHourRefresh(endHour: Int(uxPrefs.dndEndHour))
                }
                return true
            }
            // Restore persisted CAS session before inspecting or polling grades on background wake.
            try? await container.campusAuthRepository.restoreSession()
            guard !Task.isCancelled else { return false }

            let ready = await waitForMonitorReady(container.gradeReleaseMonitor, timeoutSeconds: 5)
            guard ready, !Task.isCancelled else {
                // Re-queue next refresh even if ready wait timed out while watch is still enabled.
                reconcileBackgroundRefresh(state: container.gradeReleaseMonitor.state.value, forceResubmit: true)
                return false
            }

            let scopeBefore = container.campusSessionClient.cacheScope.value
            do {
                let outcome = try await container.gradeReleaseMonitor.checkForNewGrades(
                    source: .background,
                    force: false
                )
                let scopeAfter = container.campusSessionClient.cacheScope.value
                if let payload = outcome.notification {
                    let sameAccount = scopeBefore != nil && scopeAfter == scopeBefore
                    if payload.isSessionExpired || sameAccount {
                        await postLocalNotification(payload)
                    }
                }
                reconcileBackgroundRefresh(state: container.gradeReleaseMonitor.state.value, forceResubmit: true)
                return true
            } catch {
                reconcileBackgroundRefresh(state: container.gradeReleaseMonitor.state.value, forceResubmit: true)
                return false
            }
        }

        task.expirationHandler = {
            work.cancel()
        }

        let succeeded = await work.value
        // If cancelled by expirationHandler, still ensure next refresh is scheduled if watch remains active.
        if !succeeded {
            reconcileBackgroundRefresh(state: container.gradeReleaseMonitor.state.value, forceResubmit: true)
        }
        task.setTaskCompleted(success: succeeded)
    }

    private static func waitForMonitorReady(
        _ monitor: GradeReleaseMonitor,
        timeoutSeconds: Double
    ) async -> Bool {
        if monitor.state.value.ready { return true }
        let deadline = Date().addingTimeInterval(timeoutSeconds)
        while !Task.isCancelled && Date() < deadline {
            if monitor.state.value.ready { return true }
            try? await Task.sleep(for: .milliseconds(100))
        }
        return monitor.state.value.ready
    }

    static func postLocalNotification(_ payload: GradeAlertNotification) async {
        guard await AcademicNotifications.isAuthorized() else { return }
        let content = UNMutableNotificationContent()
        content.title = payload.title
        content.body = payload.body
        content.sound = .default
        content.userInfo = [
            "deepLink": payload.deepLink,
        ]
        let identifier = payload.isSessionExpired
            ? "\(gradeWatchNotificationPrefix)session-expired"
            : "\(gradeWatchNotificationPrefix)\(payload.id)"
        let request = UNNotificationRequest(identifier: identifier, content: content, trigger: nil)
        try? await UNUserNotificationCenter.current().add(request)
    }
}
