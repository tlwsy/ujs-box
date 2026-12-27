import BackgroundTasks
import Foundation
import Network
import UserNotifications
@preconcurrency import UJSBoxShared

let feedbackWatchNotificationPrefix = "com.ujsbox.app.feedback."

@MainActor
enum FeedbackWatchBridge {
    static let refreshTaskIdentifier = "com.ujsbox.app.feedback-watch"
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

    static func reconcileBackgroundRefresh(state: FeedbackWatchUiState, forceResubmit: Bool = false) {
        guard state.ready else { return }
        guard state.shouldRunBackgroundChecks else {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: refreshTaskIdentifier)
            scheduledActive = false
            scheduledIntervalMinutes = nil
            return
        }
        let intervalMinutes = max(15, min(360, Int(state.recommendedIntervalMinutes)))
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

    static func clearDeliveredNotifications() {
        Task {
            let center = UNUserNotificationCenter.current()
            let delivered = await center.deliveredNotifications()
            let ids = delivered
                .map(\.request.identifier)
                .filter { $0.hasPrefix(feedbackWatchNotificationPrefix) }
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
            let ready = await waitForMonitorReady(container.feedbackReplyMonitor, timeoutSeconds: 5)
            guard ready, !Task.isCancelled else {
                reconcileBackgroundRefresh(state: container.feedbackReplyMonitor.state.value, forceResubmit: true)
                return false
            }

            do {
                let outcome = try await container.feedbackReplyMonitor.checkAndSync(
                    source: .background,
                    force: false
                )
                if let payload = outcome.notification {
                    await postLocalNotification(payload)
                }
                reconcileBackgroundRefresh(state: container.feedbackReplyMonitor.state.value, forceResubmit: true)
                return outcome.error == nil
            } catch {
                reconcileBackgroundRefresh(state: container.feedbackReplyMonitor.state.value, forceResubmit: true)
                return false
            }
        }

        task.expirationHandler = {
            work.cancel()
        }

        let succeeded = await work.value
        if !succeeded {
            reconcileBackgroundRefresh(state: container.feedbackReplyMonitor.state.value, forceResubmit: true)
        }
        task.setTaskCompleted(success: succeeded)
    }

    private static func waitForMonitorReady(
        _ monitor: FeedbackReplyMonitor,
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

    static func notificationAuthorizationStatus() async -> UNAuthorizationStatus {
        await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
    }

    static func requestNotificationAuthorization() async -> UNAuthorizationStatus {
        _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])
        return await notificationAuthorizationStatus()
    }

    static func postLocalNotification(_ payload: FeedbackReplyNotification) async {
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        guard settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional else {
            return
        }
        let content = UNMutableNotificationContent()
        content.title = payload.title
        content.body = payload.body
        content.sound = .default
        content.userInfo = [
            "deepLink": payload.deepLink,
        ]
        let identifier = "\(feedbackWatchNotificationPrefix)\(payload.id)"
        let request = UNNotificationRequest(identifier: identifier, content: content, trigger: nil)
        try? await UNUserNotificationCenter.current().add(request)
    }
}

/// Observes system connectivity transitions and fires only when foreground-active and network returns.
/// Background connectivity transitions are intentionally left to BGAppRefreshTask so notifications are not swallowed.
final class FeedbackNetworkMonitor: @unchecked Sendable {
    private let monitor = NWPathMonitor()
    private let queue = DispatchQueue(label: "com.ujsbox.feedback.network-monitor")
    private var sawUnavailable = false
    private var initialized = false
    private var foregroundActive = true
    private let onRestored: @MainActor () -> Void

    init(onRestored: @escaping @MainActor () -> Void) {
        self.onRestored = onRestored
        monitor.pathUpdateHandler = { [weak self] path in
            guard let self else { return }
            let isSatisfied = path.status == .satisfied
            if !self.initialized {
                self.initialized = true
                self.sawUnavailable = !isSatisfied
                return
            }
            if isSatisfied && self.sawUnavailable {
                self.sawUnavailable = false
                guard self.foregroundActive else { return }
                let callback = self.onRestored
                Task { @MainActor in
                    callback()
                }
            } else if !isSatisfied {
                self.sawUnavailable = true
            }
        }
        monitor.start(queue: queue)
    }

    func setForegroundActive(_ active: Bool) {
        queue.async { [weak self] in
            self?.foregroundActive = active
        }
    }

    func stop() {
        monitor.cancel()
    }
}
