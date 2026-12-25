import SwiftUI
@preconcurrency import UJSBoxShared

struct QuzhiAccountSummaryCard: View {
    let accountState: QuzhiAccountState?
    let onOpenLogin: () -> Void
    let onRefreshAccount: () -> Void
    let onSignOut: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            if let current = accountState {
                switch onEnum(of: current) {
                case .signedOut:
                    signedOutRow
                case .smsCodeSent(let sent):
                    HStack {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("短信验证码已发送")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.tint)
                            Text("已发送至 \(sent.maskedPhone)，请输入验证码完成登录。")
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Button(action: onOpenLogin) {
                            Text("继续登录")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                    }
                case .signedIn(let signedIn):
                    HStack {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("已登录趣智账号")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.tint)
                            Text(signedIn.balanceText.map { "¥\($0)" } ?? "刷新查看余额")
                                .font(.title3.bold())
                                .privacySensitive()
                                .monospacedDigit()
                        }
                        Spacer()
                        Button(action: onRefreshAccount) {
                            Image(systemName: "arrow.clockwise")
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .accessibilityLabel("刷新趣智余额")

                        Button(action: onSignOut) {
                            Text("退出")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }
                case .error(let err):
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        Text(domainErrorMessage(err.error))
                            .font(.subheadline)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                        HStack(spacing: UjsSpacing.sm) {
                            Button(action: onOpenLogin) {
                                Text("登录账号")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)

                            Button(action: onRefreshAccount) {
                                Text("刷新状态")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                        }
                    }
                }
            } else {
                signedOutRow
            }
        }
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    private var signedOutRow: some View {
        HStack {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text("趣智账号未登录")
                    .font(.subheadline.weight(.semibold))
                Text("使用绑定手机号通过短信验证码或密码登录，凭据与校内身份隔离。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Spacer()
            Button(action: onOpenLogin) {
                Text("登录趣智")
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)
        }
    }
}

struct QuzhiChannelHeaderCard: View {
    let channel: WaterChannel?
    let statusText: String
    let deviceId: String
    var deviceName: String = ""
    let elapsedSeconds: Int64
    let chargeFen: Int64

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            Label(channelTitle, systemImage: channelIcon)
                .font(.subheadline.weight(.semibold)).foregroundStyle(.tint)
            Text(statusText).font(.headline).monospacedDigit().privacySensitive()
            Divider()
            ViewThatFits(in: .horizontal) {
                HStack(spacing: UjsSpacing.xxl) { duration; charge }.fixedSize()
                VStack(alignment: .leading, spacing: UjsSpacing.md) { duration; charge }
            }
            Text(deviceName.isEmpty ? "设备编号：\(deviceId)" : "\(deviceName) · \(deviceId)")
                .font(.subheadline).monospacedDigit().foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(UjsSemanticColors.surfaceSecondary, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    private var duration: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("出水时长").font(.caption).foregroundStyle(.secondary)
            Text(QuzhiFormatters.formatDuration(elapsedSeconds)).font(.largeTitle.bold()).monospacedDigit()
        }
    }

    private var charge: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("用水费用").font(.caption).foregroundStyle(.secondary)
            Text(QuzhiFormatters.formatCharge(chargeFen)).font(.title.bold()).monospacedDigit()
        }
    }

    private var isBleFallback: Bool {
        guard let channel else { return false }
        switch channel {
        case .bleFallback: return true
        default: return false
        }
    }

    private var channelTitle: String {
        isBleFallback ? "BLE 弱网兜底" : "4G 云端主通道"
    }

    private var channelIcon: String {
        isBleFallback ? "antenna.radiowaves.left.and.right" : "cloud.fill"
    }
}

struct QuzhiActiveWaterView: View {
    @Namespace private var controls
    @State private var stopSubmitted = false
    let session: WaterSessionSnapshot
    let title: String
    let note: String
    let primaryTitle: String
    let primaryEnabled: Bool
    let onPrimary: () -> Void
    let onSyncDeviceStop: () -> Void
    let onSwitchBle: (() -> Void)?

    var body: some View {
        ScrollView {
            VStack(spacing: UjsSpacing.lg) {
                QuzhiChannelHeaderCard(
                    channel: session.channel,
                    statusText: "\(title) · 订单 \(QuzhiFormatters.maskOrderId(session.orderId))",
                    deviceId: session.deviceId,
                    deviceName: session.deviceName,
                    elapsedSeconds: session.elapsedSeconds,
                    chargeFen: session.chargeFen
                )

                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    Text(note)
                        .font(.body)
                        .foregroundStyle(.secondary)

                    if let onSwitchBle, !isBle(session.channel) {
                        Button(action: onSwitchBle) {
                            Text("弱网时切至蓝牙兜底通道")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(UjsSpacing.lg)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
            }
            .padding(UjsSpacing.lg)
        }
        .ujsBottomBar {
            UjsGlassContainer(spacing: UjsSpacing.sm) {
                VStack(spacing: UjsSpacing.sm) {
                    Button {
                        guard primaryEnabled, !stopSubmitted else { return }
                        stopSubmitted = true
                        onPrimary()
                    } label: {
                        Text(stopSubmitted ? "停水结算确认中…" : primaryTitle)
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                    }
                    .ujsGlassButton(prominent: true, tint: UjsSemanticColors.dangerTint)
                    .disabled(!primaryEnabled || stopSubmitted)
                    .onChange(of: primaryEnabled) { _, _ in stopSubmitted = false }
                    .ujsGlassEffectID("stop", in: controls)

                    Button(action: onSyncDeviceStop) {
                        Text("已按机身停止键 · 同步状态")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                    }
                    .ujsGlassButton(prominent: false)
                    .ujsGlassEffectID("sync", in: controls)
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.sm)
            }
        }
    }

    private func isBle(_ channel: WaterChannel) -> Bool {
        switch channel {
        case .bleFallback: return true
        default: return false
        }
    }
}
