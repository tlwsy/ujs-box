import SwiftUI
@preconcurrency import UJSBoxShared

func domainErrorMessage(_ error: DomainError) -> String {
    switch onEnum(of: error) {
    case .networkUnavailable:
        return "当前网络连接不可用，请检查校园网或移动数据。"
    case .timeout:
        return "请求响应超时，请稍后再试。"
    case .httpFailure(let failure):
        switch failure.statusCode {
        case 401, 403:
            return "当前登录状态可能已失效，请重新登录后重试。"
        case 500...599:
            return "学校或服务方系统当前繁忙，请稍后重试。"
        default:
            return "服务暂时不可用，请稍后重试。"
        }
    case .parseFailure(let failure):
        return failure.userMessage.isEmpty ? "数据解析失败，请稍后重试。" : failure.userMessage
    case .authExpired(let auth):
        return auth.userMessage.isEmpty ? "校内认证已过期，可能是你在其他设备或网页登录后导致本机下线，本地数据未丢失。" : auth.userMessage
    case .vpnConflict(let conflict):
        return conflict.userMessage.isEmpty ? "检测到当前系统网络或 VPN 可能影响校内服务访问。" : conflict.userMessage
    case .bluetoothOff:
        return "当前未开启蓝牙，请在弱网环境下开启蓝牙后重试。"
    case .bluetoothPermissionDenied:
        return "尚未获得蓝牙权限，请前往系统设置授予权限。"
    case .unknown(let unknown):
        return unknown.userMessage.isEmpty ? "发生未知问题，请稍后重试。" : unknown.userMessage
    }
}

func ujsFormatCacheFreshness(_ epochMillis: Int64?) -> String? {
    guard let epochMillis, epochMillis > 0 else { return nil }
    let syncedDate = Date(timeIntervalSince1970: TimeInterval(epochMillis) / 1000.0)
    var calendar = Calendar(identifier: .gregorian)
    let shanghai = TimeZone(identifier: "Asia/Shanghai") ?? .current
    calendar.timeZone = shanghai
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "zh_CN")
    formatter.timeZone = shanghai
    formatter.dateFormat = calendar.isDateInToday(syncedDate) ? "HH:mm" : "M/d HH:mm"
    return "同步于 \(formatter.string(from: syncedDate))"
}

struct UjsLoadingSkeletonView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isPulsing = false

    var count: Int = 3

    var body: some View {
        VStack(spacing: UjsSpacing.md) {
            ForEach(0..<count, id: \.self) { _ in
                VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                    HStack(spacing: UjsSpacing.md) {
                        RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                            .fill(UjsSemanticColors.surfaceTertiary)
                        Color.clear
                    }
                    .frame(height: UjsSpacing.lg)
                    RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        .fill(UjsSemanticColors.surfaceTertiary)
                        .frame(maxWidth: .infinity, minHeight: UjsSpacing.md, maxHeight: UjsSpacing.md)
                }
                .opacity(reduceMotion ? 1.0 : (isPulsing ? 0.55 : 1.0))
                .padding(UjsSpacing.lg)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
            }
        }
        .padding(UjsSpacing.lg)
        .frame(maxHeight: count > 1 ? .infinity : nil, alignment: .top)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("正在加载")
        .onChange(of: reduceMotion, initial: true) { _, reduced in
            if reduced {
                isPulsing = false
            } else {
                withAnimation(.easeInOut(duration: 0.9).repeatForever(autoreverses: true)) {
                    isPulsing = true
                }
            }
        }
    }
}

struct UjsEmptyStateView: View {
    let systemImage: String
    let title: String
    let description: String
    var actionTitle: String? = nil
    var onAction: (() -> Void)? = nil

    var body: some View {
        ContentUnavailableView {
            Label(title, systemImage: systemImage)
        } description: {
            Text(description)
        } actions: {
            if let actionTitle, let onAction {
                Button(action: onAction) {
                    Text(actionTitle)
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)
            }
        }
        .padding(UjsSpacing.lg)
    }
}

struct UjsErrorStateView: View {
    let error: DomainError
    var retryLabel: String = "重试"
    var messageOverride: String? = nil
    var showRetry: Bool = true
    let onRetry: () -> Void

    var body: some View {
        ContentUnavailableView {
            Label(failure.title, systemImage: failure.symbol)
        } description: {
            Text((messageOverride?.isEmpty == false ? messageOverride : nil) ?? domainErrorMessage(error))
        } actions: {
            if showRetry {
                Button(action: onRetry) {
                    Text(retryLabel)
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)
            }
        }
        .padding(UjsSpacing.lg)
    }

    private var failure: (title: String, symbol: String) {
        switch onEnum(of: error) {
        case .networkUnavailable: ("网络未连接", "wifi.slash")
        case .timeout: ("连接超时", "clock.badge.exclamationmark")
        case .authExpired: ("请重新登录", "person.crop.circle.badge.exclamationmark")
        case .bluetoothOff, .bluetoothPermissionDenied: ("蓝牙暂不可用", "antenna.radiowaves.left.and.right.slash")
        default: ("暂时无法加载", "exclamationmark.triangle")
        }
    }
}

struct UjsVpnConflictStateView: View {
    let error: DomainErrorVpnConflict
    let onRetry: () -> Void
    let onIgnoreAndContinue: () -> Void

    var body: some View {
        ContentUnavailableView {
            Label("校园网或 VPN 可能冲突", systemImage: "wifi.exclamationmark")
        } description: {
            Text("请检查校园网连接，尝试暂停代理，或将校内域名设为直连。也可以仅在本次重试时忽略提示。")
        } actions: {
            UjsGlassContainer(spacing: UjsSpacing.sm) {
                VStack(spacing: UjsSpacing.sm) {
                    Button(action: onRetry) {
                        Text("重试").frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: true)
                    .ujsGlassEffectID("retry", in: actions)
                    Button(action: onIgnoreAndContinue) {
                        Text("忽略并继续尝试").frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton()
                    .ujsGlassEffectID("ignore", in: actions)
                    .disabled(!error.canIgnore)
                }
            }
        }
    }

    @Namespace private var actions
}

struct UjsMaintenanceStateView: View {
    @Environment(\.openURL) private var openURL
    let notice: MaintenanceNotice
    @State private var unableToOpen = false

    var body: some View {
        ContentUnavailableView {
            Label(notice.title.isEmpty ? "服务维护中" : notice.title, systemImage: "wrench.and.screwdriver")
        } description: {
            Text(notice.message.isEmpty ? "当前服务维护中，请暂时使用官方应用或小程序。" : notice.message)
        } actions: {
            if let rawURL = notice.originalServiceUrl, let url = URL(string: rawURL), url.scheme != nil {
                Button {
                    openURL(url) { accepted in unableToOpen = !accepted }
                } label: {
                    Label("前往原版服务", systemImage: "arrow.up.right.square")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)
                if unableToOpen { fallback }
            } else {
                fallback
            }
        }
    }

    private var fallback: some View {
        Text("请直接打开官方应用或小程序办理。")
            .font(.footnote).foregroundStyle(.secondary)
    }
}
