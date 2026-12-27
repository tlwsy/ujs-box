import Foundation
import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

enum FeedbackPresentation {
    static let fallbackGitHubIssuesUrl = "https://github.com/tlwsy/ujs-box/issues/new/choose"

    static func relayBaseUrlFromInfoPlist() -> String? {
        guard let raw = Bundle.main.object(forInfoDictionaryKey: "UJSBoxFeedbackRelayURL") as? String else {
            return nil
        }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty || trimmed.hasPrefix("$(") {
            return nil
        }
        return trimmed
    }

    @MainActor
    static func currentDeviceInfo() -> FeedbackDeviceInfo {
        let shortVersion = (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String) ?? "0.1.0"
        let buildNumber = (Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String) ?? "1"
        let os = ProcessInfo.processInfo.operatingSystemVersion
        let osVersion = "iOS \(os.majorVersion).\(os.minorVersion).\(os.patchVersion)"
        return FeedbackDeviceInfo(
            appVersion: "\(shortVersion) (\(buildNumber))",
            osVersion: osVersion,
            deviceModel: hardwareModelIdentifier()
        )
    }

    private static func hardwareModelIdentifier() -> String {
        var systemInfo = utsname()
        uname(&systemInfo)
        let mirror = Mirror(reflecting: systemInfo.machine)
        let identifier = mirror.children.reduce(into: "") { result, element in
            guard let value = element.value as? Int8, value != 0 else { return }
            result.append(String(UnicodeScalar(UInt8(value))))
        }
        return identifier.isEmpty ? "iPhone" : identifier
    }

    static func categoryLabel(_ category: FeedbackCategory) -> String {
        switch category {
        case .bug: "问题反馈"
        case .suggestion: "功能建议"
        case .other: "其他"
        }
    }

    static func ticketStatusLabel(_ status: FeedbackTicketStatus) -> String {
        switch status {
        case .pendingSend: "待发送"
        case .open: "待处理"
        case .replied: "已回复"
        case .closed: "已关闭"
        }
    }

    static func outboxStateLabel(_ state: FeedbackOutboxState) -> String {
        switch state {
        case .pending: "待发送"
        case .uploadingAttachments: "上传截图中"
        case .submitting: "提交中"
        case .attachmentFailed: "截图上传失败"
        case .failed: "发送失败"
        case .synced: "已送达"
        }
    }

    static func attachmentStatusLabel(_ status: FeedbackAttachmentStatus) -> String {
        switch status {
        case .localPending: "待上传"
        case .uploading: "上传中"
        case .uploaded: "已上传"
        case .failed: "上传失败"
        }
    }

    static func commentStatusLabel(_ status: FeedbackCommentStatus) -> String {
        switch status {
        case .pending: "待发送"
        case .sending: "发送中"
        case .failed: "发送失败"
        }
    }

    static func statusTint(_ ticket: FeedbackTicket) -> Color {
        if ticket.outboxState == .failed || ticket.outboxState == .attachmentFailed {
            return UjsSemanticColors.dangerTint
        }
        switch ticket.ticketStatus {
        case .pendingSend: return UjsSemanticColors.warningTint
        case .open: return .secondary
        case .replied: return .accentColor
        case .closed: return .secondary
        }
    }

    static func formatTimestamp(_ epochMillis: Int64) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(epochMillis) / 1000.0)
        return date.formatted(date: .abbreviated, time: .shortened)
    }

    static func formatByteSize(_ bytes: Int32) -> String {
        let count = Int(bytes)
        if count >= 1024 * 1024 {
            return String(format: "%.1f MB", Double(count) / (1024.0 * 1024.0))
        }
        if count >= 1024 {
            return "\((count + 512) / 1024) KB"
        }
        return "\(count) B"
    }

    static func domainError(for error: FeedbackError) -> DomainError {
        switch error {
        case .network: DomainErrorNetworkUnavailable.shared
        case .timeout: DomainErrorTimeout.shared
        case .parse: DomainErrorParseFailure(userMessage: error.message)
        case .server, .rateLimited: DomainErrorHttpFailure(statusCode: 503, userMessage: error.message)
        default: DomainErrorUnknown(userMessage: error.message)
        }
    }
}
