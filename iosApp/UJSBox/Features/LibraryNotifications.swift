import Foundation
import Observation
import UserNotifications
@preconcurrency import UJSBoxShared

let libraryNotificationPrefix = "com.ujsbox.app.library."

@MainActor
@Observable
final class LibraryNotifications {
    enum Issue: Equatable, Sendable {
        case denied, authorizationFailed, schedulingFailed
    }

    private struct Alert: Sendable {
        let id: String
        let fireAtMillis: Int64
        let validUntilMillis: Int64
        let title: String
        let body: String
    }

    private(set) var issue: Issue?
    @ObservationIgnored private var desired: [Alert]?
    @ObservationIgnored private var work: Task<Void, Never>?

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

    /// Prompts for notification authorization, surfaces denied/error status, and re-reconciles pending reminders on grant.
    func requestPermissionAndRetry() async {
        let permissionIssue = await Self.requestPermission()
        if let permissionIssue {
            issue = permissionIssue
            return
        }
        issue = nil
        retry()
    }

    func receive(_ plan: LibraryReminderPlan) {
        // Ignore unready snapshots so an in-flight cleanup or valid plan is never cancelled.
        guard plan.ready else { return }
        desired = plan.alerts.map {
            Alert(
                id: libraryNotificationPrefix + $0.key,
                fireAtMillis: $0.fireAtMillis,
                validUntilMillis: $0.validUntilMillis,
                title: $0.title,
                body: $0.body
            )
        }
        retry()
    }

    func retry() {
        let previous = work
        previous?.cancel()
        guard let desired else {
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
        let delivered = await center.deliveredNotifications()
        guard !Task.isCancelled else { return nil }

        let ownedPending = requests.filter { $0.identifier.hasPrefix(libraryNotificationPrefix) }
        let ownedDelivered = delivered.filter { $0.request.identifier.hasPrefix(libraryNotificationPrefix) }

        let now = Date.now.timeIntervalSince1970 * 1_000
        let allValidById = Dictionary(
            alerts.filter { Double($0.validUntilMillis) > now }.map { ($0.id, $0) },
            uniquingKeysWith: { first, _ in first }
        )
        let upcoming = alerts.filter { Double($0.fireAtMillis) > now && Double($0.validUntilMillis) > now }
        let upcomingIds = Set(upcoming.map(\.id))

        let stalePending = ownedPending.map(\.identifier).filter { !upcomingIds.contains($0) }
        if !stalePending.isEmpty {
            center.removePendingNotificationRequests(withIdentifiers: stalePending)
        }

        // Remove delivered library notifications that were cleared, expired, or replaced by a newer revision,
        // while keeping a just-delivered notification that still matches the current valid alert revision.
        let staleDelivered = ownedDelivered.compactMap { notification -> String? in
            let id = notification.request.identifier
            guard let active = allValidById[id] else { return id }
            let content = notification.request.content
            let deliveredAt = (content.userInfo["fireAtMillis"] as? NSNumber)?.int64Value
            let sameRevision = deliveredAt == active.fireAtMillis
                && content.title == active.title
                && content.body == active.body
            return sameRevision ? nil : id
        }
        if !staleDelivered.isEmpty {
            center.removeDeliveredNotifications(withIdentifiers: staleDelivered)
        }

        guard !upcoming.isEmpty else { return nil }
        guard await isAuthorized() else { return .denied }

        var failure: Issue?
        for alert in upcoming {
            guard !Task.isCancelled else { return nil }
            let existing = ownedPending.first { $0.identifier == alert.id }
            if let content = existing?.content,
               (content.userInfo["fireAtMillis"] as? NSNumber)?.int64Value == alert.fireAtMillis,
               content.title == alert.title,
               content.body == alert.body { continue }

            let delay = Date(timeIntervalSince1970: Double(alert.fireAtMillis) / 1_000).timeIntervalSinceNow
            guard delay > 0 else { continue }
            let content = UNMutableNotificationContent()
            content.title = alert.title
            content.body = alert.body
            content.sound = .default
            content.userInfo = [
                "fireAtMillis": alert.fireAtMillis,
                "deepLink": "ujsbox://study"
            ]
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
