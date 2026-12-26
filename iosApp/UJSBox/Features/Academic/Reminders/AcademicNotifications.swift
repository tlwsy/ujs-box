import Foundation
import Observation
import SwiftUI
import UIKit
import UserNotifications
@preconcurrency import UJSBoxShared

let academicNotificationPrefix = "com.ujsbox.app.academic."
private let pangguaiNotificationPrefix = "com.ujsbox.app.pangguai."

/// Unified foreground banner & tap-to-deep-link delegate shared by both Academic and Pangguai notifications.
final class UjsNotificationCenterDelegate: NSObject, UNUserNotificationCenterDelegate, @unchecked Sendable {
    private let onDeepLink: @MainActor @Sendable (URL) -> Void

    init(onDeepLink: @escaping @MainActor @Sendable (URL) -> Void) {
        self.onDeepLink = onDeepLink
        super.init()
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        let id = notification.request.identifier
        if id.hasPrefix(academicNotificationPrefix) ||
            id.hasPrefix(gradeWatchNotificationPrefix) ||
            id.hasPrefix(pangguaiNotificationPrefix) ||
            id.hasPrefix(parcelNotificationPrefix) {
            return [.banner, .list, .sound]
        }
        return []
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        let identifier = response.notification.request.identifier
        let userInfo = response.notification.request.content.userInfo
        if let raw = userInfo["deepLink"] as? String,
           let url = URL(string: raw),
           url.scheme?.lowercased() == "ujsbox" {
            await onDeepLink(url)
            return
        }
        if identifier.hasPrefix(gradeWatchNotificationPrefix),
           let fallback = URL(string: "ujsbox://academic?tab=grades") {
            await onDeepLink(fallback)
        } else if identifier.hasPrefix(academicNotificationPrefix),
           let fallback = URL(string: "ujsbox://academic") {
            await onDeepLink(fallback)
        } else if identifier.hasPrefix(pangguaiNotificationPrefix),
                  let fallback = URL(string: "ujsbox://laundry") {
            await onDeepLink(fallback)
        } else if response.notification.request.identifier.hasPrefix(parcelNotificationPrefix),
                  let fallback = URL(string: "ujsbox://parcel") {
            await onDeepLink(fallback)
        }
    }
}

/// Async reconciler for timetable pre-class & evening digest local notifications.
/// Strictly manages only `com.ujsbox.app.academic.*` identifiers and never touches Pangguai reminders.
@MainActor
@Observable
final class AcademicNotifications {
    enum Issue: Equatable, Sendable {
        case denied, authorizationFailed, schedulingFailed
    }

    private struct Alert: Sendable {
        let id: String
        let fireAtMillis: Int64
        let validUntilMillis: Int64
        let title: String
        let body: String
        let deepLink: String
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
        case .authorized, .provisional, .ephemeral:
            return true
        default:
            return false
        }
    }

    func receive(_ plan: CourseReminderPlan) {
        desired = plan.ready ? plan.alerts.map {
            Alert(
                id: academicNotificationPrefix + $0.key,
                fireAtMillis: $0.fireAtMillis,
                validUntilMillis: $0.validUntilMillis,
                title: $0.title,
                body: $0.body,
                deepLink: $0.deepLink
            )
        } : nil
        retry()
    }

    func retry() {
        let previous = work
        previous?.cancel()
        guard let desired else {
            // Unready plan != empty plan; never wipe existing notifications before hydration completes.
            issue = nil
            return
        }
        work = Task {
            await previous?.value
            guard !Task.isCancelled else { return }
            let result = await Self.reconcile(desired)
            if !Task.isCancelled {
                issue = result
            }
        }
    }

    private nonisolated static func reconcile(_ alerts: [Alert]) async -> Issue? {
        let center = UNUserNotificationCenter.current()
        let requests = await center.pendingNotificationRequests()
        guard !Task.isCancelled else { return nil }

        let owned = requests.filter { $0.identifier.hasPrefix(academicNotificationPrefix) }
        let nowMillis = Date.now.timeIntervalSince1970 * 1_000
        let upcoming = alerts.filter {
            Double($0.fireAtMillis) > nowMillis && Double($0.validUntilMillis) > nowMillis
        }
        let desiredIds = Set(upcoming.map(\.id))
        let stale = owned.map(\.identifier).filter { !desiredIds.contains($0) }
        if !stale.isEmpty {
            center.removePendingNotificationRequests(withIdentifiers: stale)
        }
        guard !upcoming.isEmpty else { return nil }

        guard await isAuthorized() else { return .denied }

        var failure: Issue?
        for alert in upcoming {
            guard !Task.isCancelled else { return nil }
            let existing = owned.first { $0.identifier == alert.id }
            if let content = existing?.content,
               (content.userInfo["fireAtMillis"] as? NSNumber)?.int64Value == alert.fireAtMillis,
               content.title == alert.title,
               content.body == alert.body {
                continue
            }

            let delay = Date(timeIntervalSince1970: Double(alert.fireAtMillis) / 1_000).timeIntervalSinceNow
            guard delay > 0 else { continue }

            let content = UNMutableNotificationContent()
            content.title = alert.title
            content.body = alert.body
            content.sound = .default
            content.userInfo = [
                "fireAtMillis": alert.fireAtMillis,
                "deepLink": alert.deepLink,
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

struct AcademicNotificationNotice: View {
    @Environment(\.openURL) private var openURL
    let issue: AcademicNotifications.Issue
    let retry: () -> Void

    var body: some View {
        HStack(spacing: UjsSpacing.sm) {
            Image(systemName: "bell.slash")
                .foregroundStyle(UjsSemanticColors.warningTint)
                .accessibilityHidden(true)
            Text(message)
                .font(.footnote)
                .foregroundStyle(.secondary)
            Spacer(minLength: 0)
            Button(action: handleAction) {
                Text(issue == .denied ? "去设置" : "重试")
                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
            }
            .fixedSize(horizontal: true, vertical: false)
            .buttonStyle(.borderless)
        }
    }

    private var message: String {
        switch issue {
        case .denied:
            return "系统通知未开启，课前提醒无法送达。"
        case .authorizationFailed:
            return "无法获取通知权限，请重试。"
        case .schedulingFailed:
            return "部分课程提醒未能排入系统通知，请重试。"
        }
    }

    private func handleAction() {
        if issue == .denied {
            if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
                openURL(url)
            }
        } else {
            retry()
        }
    }
}
