import Foundation
import Observation
import UserNotifications
@preconcurrency import UJSBoxShared

private let pangguaiPrefix = "com.ujsbox.app.pangguai."

private final class PangguaiNotificationDelegate: NSObject, UNUserNotificationCenterDelegate {
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        notification.request.identifier.hasPrefix(pangguaiPrefix) ? [.banner, .list, .sound] : []
    }
}

@MainActor
@Observable
final class PangguaiNotifications {
    enum Issue: Equatable, Sendable {
        case denied, authorizationFailed, schedulingFailed
    }

    // Only value snapshots, never SKIE objects, cross the main actor boundary.
    private struct Alert: Sendable {
        let id: String
        let fireAtMillis: Int64
        let title: String
        let body: String
    }

    private(set) var issue: Issue?
    private let delegate = PangguaiNotificationDelegate()
    @ObservationIgnored private var desired: [Alert]?
    @ObservationIgnored private var work: Task<Void, Never>?

    init() {
        let center = UNUserNotificationCenter.current()
        if center.delegate == nil { center.delegate = delegate }
    }

    // Prompt only after the user explicitly starts or replaces a reminder.
    static func requestPermission() async -> Issue? {
        do {
            let allowed = try await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
            return allowed ? nil : .denied
        } catch {
            return .authorizationFailed
        }
    }

    nonisolated static func isAuthorized() async -> Bool {
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        switch settings.authorizationStatus {
        case .authorized, .provisional, .ephemeral: return true
        default: return false
        }
    }

    func receive(_ plan: LaundryReminderPlan) {
        desired = plan.ready ? plan.alerts.map {
            Alert(id: pangguaiPrefix + $0.key, fireAtMillis: $0.fireAtMillis, title: $0.title, body: $0.body)
        } : nil
        retry()
    }

    func retry() {
        // An in-flight add may still finish after cancellation. Let it finish before
        // reading the next pending set, including after a trip to Settings.
        let previous = work
        previous?.cancel()
        guard let desired else {
            // Not restored yet, NOT an empty plan. Never clear pending requests here.
            issue = nil
            return
        }
        work = Task {
            await previous?.value
            guard !Task.isCancelled else { return }
            let result = await Self.reconcile(desired)
            if !Task.isCancelled { issue = result }
        }
    }

    private nonisolated static func reconcile(_ alerts: [Alert]) async -> Issue? {
        let center = UNUserNotificationCenter.current()
        let requests = await center.pendingNotificationRequests()
        guard !Task.isCancelled else { return nil }
        let owned = requests.filter { $0.identifier.hasPrefix(pangguaiPrefix) }
        // A plan can still contain elapsed deadlines while monitoring is suspended.
        let now = Date.now.timeIntervalSince1970 * 1_000
        let upcoming = alerts.filter { Double($0.fireAtMillis) > now }
        let ids = Set(upcoming.map(\.id))
        let stale = owned.map(\.identifier).filter { !ids.contains($0) }
        if !stale.isEmpty { center.removePendingNotificationRequests(withIdentifiers: stale) }
        guard !upcoming.isEmpty else { return nil }

        guard await isAuthorized() else { return .denied }

        var failure: Issue?
        for alert in upcoming {
            guard !Task.isCancelled else { return nil }
            // The shared key survives ETA and name changes. Re-adding the same
            // identifier replaces the old request, including its trigger.
            let existing = owned.first { $0.identifier == alert.id }
            if let content = existing?.content,
               (content.userInfo["fireAtMillis"] as? NSNumber)?.int64Value == alert.fireAtMillis,
               content.title == alert.title, content.body == alert.body { continue }

            // Never replay already-delivered alerts when returning to the foreground.
            let delay = Date(timeIntervalSince1970: Double(alert.fireAtMillis) / 1_000).timeIntervalSinceNow
            guard delay > 0 else { continue }
            let content = UNMutableNotificationContent()
            content.title = alert.title
            content.body = alert.body
            content.sound = .default
            content.userInfo = ["fireAtMillis": alert.fireAtMillis]
            let trigger = UNTimeIntervalNotificationTrigger(timeInterval: delay, repeats: false)
            do {
                try await center.add(UNNotificationRequest(identifier: alert.id, content: content, trigger: trigger))
            } catch {
                if existing != nil, !Task.isCancelled {
                    center.removePendingNotificationRequests(withIdentifiers: [alert.id])
                }
                failure = .schedulingFailed
            }
        }
        return failure
    }
}
