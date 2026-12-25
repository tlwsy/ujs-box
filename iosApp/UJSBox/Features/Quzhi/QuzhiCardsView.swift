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
                            Text("趣智余额")
                                .font(.caption)
                                .foregroundStyle(.secondary)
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
                Text("登录后即可扫码开启饮水机。")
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
            Text("使用时长").font(.caption).foregroundStyle(.secondary)
            Text(QuzhiFormatters.formatDuration(elapsedSeconds)).font(.largeTitle.bold()).monospacedDigit()
        }
    }

    private var charge: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("当前计费").font(.caption).foregroundStyle(.secondary)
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
    @State private var showDetails = false
    let session: WaterSessionSnapshot
    let title: String
    let note: String
    let primaryTitle: String
    let primaryEnabled: Bool
    var isStarting: Bool = false
    var tickLiveDuration: Bool = false
    let onPrimary: () -> Void
    let onSyncDeviceStop: () -> Void
    let onSwitchBle: (() -> Void)?

    var body: some View {
        ScrollView {
            VStack(spacing: UjsSpacing.lg) {
                VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                    HStack(alignment: .center, spacing: UjsSpacing.sm) {
                        Image(systemName: "drop.fill")
                            .font(.title2)
                            .foregroundStyle(.tint)
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text(title)
                                .font(.title2.bold())
                            Text(QuzhiPresentation.deviceTitle(session))
                                .font(.subheadline)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        QuzhiCompactChannelBadge(channel: session.channel)
                    }

                    if tickLiveDuration && session.startedAtEpochMillis > 0 {
                        TimelineView(.periodic(from: .now, by: 1.0)) { context in
                            metricsRow(elapsed: QuzhiPresentation.liveElapsedSeconds(session, at: context.date))
                        }
                    } else {
                        metricsRow(elapsed: session.elapsedSeconds)
                    }

                    if isStarting {
                        ProgressView()
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }

                    Text(note)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(UjsSpacing.xl)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )

                QuzhiSecondaryDetailsCard(
                    title: "更多详情与操作",
                    isExpanded: $showDetails,
                    session: session
                ) {
                    Button(action: onSyncDeviceStop) {
                        Text("已按机身停止键？立即同步")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)

                    if let onSwitchBle, !isBle(session.channel) {
                        Button(action: onSwitchBle) {
                            Text("弱网切至蓝牙兜底通道")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }
                }
            }
            .padding(UjsSpacing.lg)
        }
        .ujsBottomBar {
            UjsGlassContainer(spacing: UjsSpacing.sm) {
                Button {
                    guard primaryEnabled, !stopSubmitted else { return }
                    stopSubmitted = true
                    onPrimary()
                } label: {
                    Text(stopSubmitted ? "正在停水…" : primaryTitle)
                        .font(.headline)
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                }
                .ujsGlassButton(prominent: true, tint: UjsSemanticColors.dangerTint)
                .disabled(!primaryEnabled || stopSubmitted)
                .onChange(of: primaryEnabled) { _, _ in stopSubmitted = false }
                .ujsGlassEffectID("stop", in: controls)
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.sm)
            }
        }
    }

    @ViewBuilder
    private func metricsRow(elapsed: Int64) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: UjsSpacing.xxxl) {
                durationMetric(elapsed)
                chargeMetric
            }
            .fixedSize()
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                durationMetric(elapsed)
                chargeMetric
            }
        }
    }

    private func durationMetric(_ elapsed: Int64) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("已用时长")
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(QuzhiFormatters.formatDuration(elapsed))
                .font(.largeTitle.bold())
                .monospacedDigit()
        }
    }

    private var chargeMetric: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("当前费用")
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(QuzhiFormatters.formatCharge(session.chargeFen))
                .font(.largeTitle.bold())
                .monospacedDigit()
        }
    }

    private func isBle(_ channel: WaterChannel) -> Bool {
        switch channel {
        case .bleFallback: return true
        default: return false
        }
    }
}

struct QuzhiSettlingPaneView: View {
    let session: WaterSessionSnapshot
    let onManualReconcile: () -> Void
    @State private var showDetails = false

    var body: some View {
        ScrollView {
            VStack(spacing: UjsSpacing.lg) {
                VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                    HStack(alignment: .center, spacing: UjsSpacing.md) {
                        ProgressView()
                            .controlSize(.regular)
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("结算中…")
                                .font(.title2.bold())
                            Text(QuzhiPresentation.deviceTitle(session))
                                .font(.subheadline)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        QuzhiCompactChannelBadge(channel: session.channel)
                    }

                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: UjsSpacing.xxxl) {
                            settlingDuration
                            settlingCharge
                        }
                        .fixedSize()
                        VStack(alignment: .leading, spacing: UjsSpacing.md) {
                            settlingDuration
                            settlingCharge
                        }
                    }

                    Text("正在自动核对消费账单，完成后将自动刷新。")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(UjsSpacing.xl)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )

                QuzhiSecondaryDetailsCard(
                    title: "查看订单详情",
                    isExpanded: $showDetails,
                    session: session
                ) {
                    Button(action: onManualReconcile) {
                        Text("立即刷新核对")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                }
            }
            .padding(UjsSpacing.lg)
        }
    }

    private var settlingDuration: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("已用时长")
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(QuzhiFormatters.formatDuration(session.elapsedSeconds))
                .font(.title.bold())
                .monospacedDigit()
        }
    }

    private var settlingCharge: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("结算费用")
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(session.chargeFen > 0 ? QuzhiFormatters.formatCharge(session.chargeFen) : "核算中")
                .font(.title.bold())
                .monospacedDigit()
        }
    }
}

private struct QuzhiCompactChannelBadge: View {
    let channel: WaterChannel

    private var isBle: Bool {
        switch channel {
        case .bleFallback: return true
        default: return false
        }
    }

    var body: some View {
        Label(
            isBle ? "BLE 兜底" : "在线",
            systemImage: isBle ? "antenna.radiowaves.left.and.right" : "cloud.fill"
        )
        .font(.caption.weight(.semibold))
        .foregroundStyle(.secondary)
        .padding(.horizontal, UjsSpacing.md)
        .padding(.vertical, UjsSpacing.xs)
        .background(UjsSemanticColors.surfaceTertiary, in: Capsule())
    }
}

private struct QuzhiSecondaryDetailsCard<Actions: View>: View {
    let title: String
    @Binding var isExpanded: Bool
    let session: WaterSessionSnapshot
    @ViewBuilder let actions: () -> Actions

    var body: some View {
        DisclosureGroup(title, isExpanded: $isExpanded) {
            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                Divider()
                LabeledContent("通信通道", value: QuzhiPresentation.channelTitle(session.channel))
                    .font(.footnote)
                LabeledContent("设备编号", value: session.deviceId)
                    .font(.footnote)
                    .monospacedDigit()
                LabeledContent("订单编号", value: QuzhiFormatters.maskOrderId(session.orderId))
                    .font(.footnote)
                    .monospacedDigit()
                    .privacySensitive()
                actions()
                    .padding(.top, UjsSpacing.xs)
            }
            .padding(.top, UjsSpacing.sm)
        }
        .font(.subheadline.weight(.medium))
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }
}
