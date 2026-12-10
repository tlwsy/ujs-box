import SwiftUI
@preconcurrency import UJSBoxShared

struct LifeTabView: View {
    enum ServiceCategory: Int, CaseIterable {
        case quzhi
        case pangguai

        var title: String {
            switch self {
            case .quzhi: return "趣智饮水"
            case .pangguai: return "胖乖洗衣"
            }
        }
    }

    @State private var selectedCategory: ServiceCategory = .quzhi

    var body: some View {
        VStack(spacing: UjsSpacing.md) {
            Picker("生活服务", selection: $selectedCategory) {
                ForEach(ServiceCategory.allCases, id: \.self) { category in
                    Text(category.title).tag(category)
                }
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.top, UjsSpacing.sm)

            switch selectedCategory {
            case .quzhi:
                QuzhiWaterSection()
            case .pangguai:
                PangguaiLaundrySection()
            }
        }
    }
}

private struct QuzhiWaterSection: View {
    @Environment(UjsSession.self) private var session
    @State private var uiState: WaterSessionUiState?
    @State private var hapticCount = 0

    var body: some View {
        Group {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView()
                case .maintenance(let m):
                    UjsMaintenanceStateView(notice: m.notice)
                case .error(let err):
                    UjsErrorStateView(error: err.error) {
                        hapticCount += 1
                        session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                    }
                case .idle(let idle):
                    ScrollView {
                        VStack(spacing: UjsSpacing.lg) {
                            WaterChannelHeaderCard(
                                channel: nil,
                                statusText: "4G 云端主通道就绪（蓝牙关闭不阻断出水）",
                                deviceId: idle.devices.first?.deviceId ?? "待选设备",
                                elapsedSeconds: 0,
                                chargeFen: 0
                            )

                            ForEach(idle.devices, id: \.deviceId) { device in
                                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                                    Text(device.name)
                                        .font(.headline)
                                    Text("设备编号：\(device.deviceId)")
                                        .font(.subheadline)
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)

                                    Button {
                                        hapticCount += 1
                                        session.quzhiViewModel.onEvent(event: WaterSessionUiEventStart(deviceId: device.deviceId))
                                    } label: {
                                        Text("开启出水（4G 主通道）")
                                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                                    }
                                    .ujsGlassButton(prominent: true)
                                }
                                .padding(UjsSpacing.lg)
                                .background(
                                    UjsSemanticColors.surfaceSecondary,
                                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                )
                            }
                        }
                        .padding(UjsSpacing.lg)
                    }

                case .starting(let starting):
                    ActiveWaterView(
                        session: starting.session,
                        title: "正在开启水阀...",
                        note: "已持久化当前订单上下文，正在等待云端或设备通道回执。",
                        primaryTitle: "正在开水...",
                        primaryEnabled: false,
                        onPrimary: {},
                        onSyncDeviceStop: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSyncDeviceStop.shared)
                        },
                        onSwitchBle: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSwitchToBleFallback.shared)
                        }
                    )

                case .dispensing(let dispensing):
                    ActiveWaterView(
                        session: dispensing.session,
                        title: "正在出水中",
                        note: "可在此点击停水，或直接按机身停止键结束。若在机身按停止键，可点击同步或等待回执确认。",
                        primaryTitle: "点击停水结算",
                        primaryEnabled: true,
                        onPrimary: {
                            hapticCount += 1
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventStop.shared)
                        },
                        onSyncDeviceStop: {
                            hapticCount += 1
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSyncDeviceStop.shared)
                        },
                        onSwitchBle: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSwitchToBleFallback.shared)
                        }
                    )

                case .stoppingConfirming(let stopping):
                    ActiveWaterView(
                        session: stopping.session,
                        title: "停水结算确认中",
                        note: "正在向云端/设备核对最终停水回执，请勿强制清理订单上下文。",
                        primaryTitle: "结算确认中...",
                        primaryEnabled: false,
                        onPrimary: {},
                        onSyncDeviceStop: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSyncDeviceStop.shared)
                        },
                        onSwitchBle: nil
                    )

                case .reconcilingUnsettled(let reconciling):
                    ScrollView {
                        VStack(spacing: UjsSpacing.lg) {
                            WaterChannelHeaderCard(
                                channel: reconciling.session.channel,
                                statusText: "结算核对中 · 订单 \(reconciling.session.orderId)",
                                deviceId: reconciling.session.deviceId,
                                elapsedSeconds: reconciling.session.elapsedSeconds,
                                chargeFen: reconciling.session.chargeFen
                            )

                            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                                Label("存在未确认结算的控水订单", systemImage: "exclamationmark.triangle")
                                    .font(.headline)
                                    .foregroundStyle(UjsSemanticColors.dangerTint)

                                Text(reconciling.error.map(domainErrorMessage) ?? "请完成幂等订单核对；若已按机身停止键，联网或重连后将自动补结算。")
                                    .font(.body)
                                    .foregroundStyle(.secondary)

                                Button {
                                    hapticCount += 1
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                                } label: {
                                    Text("立即核对未结算订单")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                                }
                                .ujsGlassButton(prominent: true, tint: UjsSemanticColors.warningTint)

                                Button {
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventSwitchToBleFallback.shared)
                                } label: {
                                    Text("切换至 BLE 弱网兜底核对")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                }
                                .ujsGlassButton(prominent: false)
                            }
                            .padding(UjsSpacing.lg)
                            .background(
                                UjsSemanticColors.warningTint.opacity(0.14),
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                        }
                        .padding(UjsSpacing.lg)
                    }

                case .blePermissionNeeded(let ble):
                    ScrollView {
                        VStack(spacing: UjsSpacing.lg) {
                            WaterChannelHeaderCard(
                                channel: ble.session.channel,
                                statusText: "弱网切换 BLE 兜底通道受阻",
                                deviceId: ble.session.deviceId,
                                elapsedSeconds: ble.session.elapsedSeconds,
                                chargeFen: ble.session.chargeFen
                            )

                            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                                Label("弱网 BLE 兜底需要蓝牙与授权", systemImage: "antenna.radiowaves.left.and.right")
                                    .font(.headline)
                                    .foregroundStyle(UjsSemanticColors.warningTint)

                                Text(domainErrorMessage(ble.reason))
                                    .font(.body)
                                    .foregroundStyle(.secondary)

                                Button {
                                    hapticCount += 1
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                                } label: {
                                    Text("开启/授权后继续核对订单")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                                }
                                .ujsGlassButton(prominent: true)
                            }
                            .padding(UjsSpacing.lg)
                            .background(
                                UjsSemanticColors.warningTint.opacity(0.14),
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                        }
                        .padding(UjsSpacing.lg)
                    }

                case .settled(let settled):
                    ScrollView {
                        VStack(spacing: UjsSpacing.lg) {
                            WaterChannelHeaderCard(
                                channel: settled.session.channel,
                                statusText: "本次控水已结算（\(stopTriggerTitle(settled.session.stopTrigger))）",
                                deviceId: settled.session.deviceId,
                                elapsedSeconds: settled.session.elapsedSeconds,
                                chargeFen: settled.session.chargeFen
                            )

                            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                                Label("已确认权威回执并完成结算", systemImage: "checkmark.seal.fill")
                                    .font(.headline)
                                    .foregroundStyle(UjsSemanticColors.successTint)
                                Text("订单号：\(settled.session.orderId)")
                                    .font(.subheadline)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(UjsSpacing.lg)
                            .background(
                                UjsSemanticColors.successTint.opacity(0.14),
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )

                            Button {
                                hapticCount += 1
                                session.quzhiViewModel.onEvent(event: WaterSessionUiEventStart(deviceId: settled.session.deviceId))
                            } label: {
                                Text("再次使用当前设备")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                            }
                            .ujsGlassButton(prominent: true)
                        }
                        .padding(UjsSpacing.lg)
                    }
                }
            } else {
                UjsLoadingSkeletonView()
            }
        }
        .task {
            for await next in session.quzhiViewModel.state {
                uiState = next
            }
        }
        .sensoryFeedback(.impact(weight: .medium), trigger: hapticCount)
    }
}

private struct WaterChannelHeaderCard: View {
    let channel: WaterChannel?
    let statusText: String
    let deviceId: String
    let elapsedSeconds: Int64
    let chargeFen: Int64

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            Label(channelTitle, systemImage: channelIcon)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.tint)

            Text(statusText)
                .font(.headline)

            HStack {
                Text("设备：\(deviceId)")
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                Spacer()
                Text("\(formatWaterDuration(elapsedSeconds)) · \(formatWaterCharge(chargeFen))")
                    .font(.headline)
                    .monospacedDigit()
            }
        }
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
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

private struct ActiveWaterView: View {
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
                WaterChannelHeaderCard(
                    channel: session.channel,
                    statusText: "\(title) · 订单 \(session.orderId)",
                    deviceId: session.deviceId,
                    elapsedSeconds: session.elapsedSeconds,
                    chargeFen: session.chargeFen
                )

                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    Text(note)
                        .font(.body)
                        .foregroundStyle(.secondary)

                    Button(action: onPrimary) {
                        Text(primaryTitle)
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                    }
                    .ujsGlassButton(prominent: true, tint: UjsSemanticColors.dangerTint)
                    .disabled(!primaryEnabled)

                    Button(action: onSyncDeviceStop) {
                        Text("已按机身停止键 · 同步状态")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: false)

                    if let onSwitchBle, !isBle(session.channel) {
                        Button(action: onSwitchBle) {
                            Text("弱网时切至蓝牙兜底通道")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                    }
                }
                .padding(UjsSpacing.lg)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
            }
            .padding(UjsSpacing.lg)
        }
    }

    private func isBle(_ channel: WaterChannel) -> Bool {
        switch channel {
        case .bleFallback: return true
        default: return false
        }
    }
}

private struct PangguaiLaundrySection: View {
    @Environment(UjsSession.self) private var session
    @State private var uiState: PangguaiUiState?

    var body: some View {
        Group {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView()
                case .empty:
                    UjsEmptyStateView(
                        systemImage: "washer",
                        title: "暂无洗衣设备状态",
                        description: "连接宿舍楼栋设备后将实时展示空闲与倒计时信息，当前可加载示例状态预览。",
                        actionTitle: "加载示例设备"
                    ) {
                        session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .content))
                    }
                case .error(let err):
                    UjsErrorStateView(error: err.error) {
                        session.pangguaiViewModel.onEvent(event: PangguaiUiEventRefresh.shared)
                    }
                case .maintenance(let m):
                    UjsMaintenanceStateView(notice: m.notice)
                case .content(let content):
                    List(content.devices, id: \.deviceId) { device in
                        HStack {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Text(device.name)
                                    .font(.headline)
                                Text(device.available ? "空闲可用" : "运行中")
                                    .font(.subheadline)
                                    .foregroundStyle(device.available ? AnyShapeStyle(.tint) : AnyShapeStyle(.secondary))
                            }
                            Spacer()
                            Text(device.remainingMinutes.map { "剩余 \($0.intValue) 分钟" } ?? "可预约")
                                .font(.subheadline.weight(.medium))
                                .monospacedDigit()
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            } else {
                UjsLoadingSkeletonView()
            }
        }
        .task {
            for await next in session.pangguaiViewModel.state {
                uiState = next
            }
        }
    }
}

private func formatWaterDuration(_ seconds: Int64) -> String {
    let safe = max(0, seconds)
    let mins = safe / 60
    let secs = safe % 60
    return String(format: "%02lld:%02lld", mins, secs)
}

private func formatWaterCharge(_ chargeFen: Int64) -> String {
    let safe = max(0, chargeFen)
    return String(format: "¥%lld.%02lld", safe / 100, safe % 100)
}

private func stopTriggerTitle(_ trigger: WaterStopTrigger) -> String {
    switch trigger {
    case .appButton: return "App 按钮停水"
    case .devicePhysicalButton: return "机身物理按键停水"
    case .unknown: return "未知停水来源"
    }
}
