import SwiftUI
import UIKit

struct PangguaiNotificationNotice: View {
    @Environment(\.openURL) private var openURL
    let issue: PangguaiNotifications.Issue
    let retry: () -> Void

    var body: some View {
        HStack(spacing: UjsSpacing.sm) {
            Image(systemName: "bell.slash.fill")
                .foregroundStyle(UjsSemanticColors.warningTint)
                .accessibilityHidden(true)
            Text(message).font(.footnote)
            Spacer(minLength: 0)
            Button(action: act) {
                Text(issue == .denied ? "去设置" : "重试")
                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
            }
            .fixedSize(horizontal: true, vertical: false)
            .buttonStyle(.borderless)
        }
    }

    private var message: String {
        switch issue {
        case .denied: "通知未开启。请在系统设置中允许通知。"
        case .authorizationFailed: "无法获取通知权限，请重试。"
        case .schedulingFailed: "部分设备提醒未能加入系统通知，请重试。"
        }
    }

    private func act() {
        if issue == .denied {
            if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) }
        } else {
            retry()
        }
    }
}
