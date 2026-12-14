import SwiftUI
@preconcurrency import UJSBoxShared

func domainErrorMessage(_ error: DomainError) -> String {
    switch onEnum(of: error) {
    case .networkUnavailable:
        return "当前网络连接不可用，请检查校园网或移动数据。"
    case .timeout:
        return "请求响应超时，请稍后再试。"
    case .httpFailure(let failure):
        return "服务暂时返回异常（状态 \(failure.statusCode)），请稍后重试。"
    case .parseFailure(let failure):
        return failure.userMessage.isEmpty ? "数据解析失败，请稍后重试。" : failure.userMessage
    case .authExpired(let auth):
        return auth.userMessage.isEmpty ? "校园登录状态已过期，请重新登录。" : auth.userMessage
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

struct UjsLoadingSkeletonView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isPulsing = false

    var count: Int = 3

    var body: some View {
        VStack(spacing: UjsSpacing.md) {
            ForEach(0..<count, id: \.self) { _ in
                VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                    RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        .fill(UjsSemanticColors.surfaceTertiary)
                        .frame(maxWidth: 180, minHeight: UjsSpacing.lg, maxHeight: UjsSpacing.lg)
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
            Spacer()
        }
        .padding(UjsSpacing.lg)
        .onAppear {
            guard !reduceMotion else { return }
            withAnimation(.easeInOut(duration: 0.9).repeatForever(autoreverses: true)) {
                isPulsing = true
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
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
            }
        }
        .padding(UjsSpacing.lg)
    }
}

struct UjsErrorStateView: View {
    let error: DomainError
    var retryLabel: String = "重试"
    let onRetry: () -> Void

    var body: some View {
        ContentUnavailableView {
            Label("暂时无法加载", systemImage: "exclamationmark.triangle")
        } description: {
            Text(domainErrorMessage(error))
        } actions: {
            Button(action: onRetry) {
                Text(retryLabel)
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)
        }
        .padding(UjsSpacing.lg)
    }
}

struct UjsVpnConflictStateView: View {
    let error: DomainErrorVpnConflict
    let onRetry: () -> Void
    let onIgnoreAndContinue: () -> Void

    var body: some View {
        VStack(spacing: UjsSpacing.lg) {
            Image(systemName: "wifi.exclamationmark")
                .font(.largeTitle)
                .foregroundStyle(.tint)

            Text("疑似 VPN 或网络环境冲突")
                .font(.headline)

            Text("\(error.userMessage.isEmpty ? "校园服务暂不可达。" : error.userMessage) 请尝试关闭代理/VPN 或将校内域名加入分流白名单后重试。")
                .font(.body)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            VStack(spacing: UjsSpacing.sm) {
                Button(action: onRetry) {
                    Text("重试")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)

                if error.canIgnore {
                    Button(action: onIgnoreAndContinue) {
                        Text("忽略并继续尝试")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                }
            }
        }
        .padding(UjsSpacing.xxl)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
        .padding(UjsSpacing.lg)
    }
}

struct UjsMaintenanceStateView: View {
    @Environment(\.openURL) private var openURL
    let notice: MaintenanceNotice

    var body: some View {
        VStack(spacing: UjsSpacing.lg) {
            Image(systemName: "wrench.and.screwdriver")
                .font(.largeTitle)
                .foregroundStyle(.secondary)

            Text(notice.title.isEmpty ? "服务维护中" : notice.title)
                .font(.headline)

            Text(notice.message.isEmpty ? "当前第三方接入暂时关闭，请使用原版服务。" : notice.message)
                .font(.body)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            if let rawUrl = notice.originalServiceUrl, let url = URL(string: rawUrl) {
                Button {
                    openURL(url)
                } label: {
                    Text("前往原版服务")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
            }
        }
        .padding(UjsSpacing.xxl)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
        .padding(UjsSpacing.lg)
    }
}
