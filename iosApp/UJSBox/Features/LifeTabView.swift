import SwiftUI
@preconcurrency import UJSBoxShared

struct LifeTabView: View {
    @Environment(UjsSession.self) private var session
    let tab: UjsSession.AppTab
    let route: UjsSession.ServiceRoute

    var body: some View {
        VStack(spacing: UjsSpacing.md) {
            Picker("生活服务", selection: Binding(
                get: { route },
                set: { session.paths[tab] = [$0] }
            )) {
                Text("趣智饮水").tag(UjsSession.ServiceRoute.water)
                Text("胖乖洗衣").tag(UjsSession.ServiceRoute.laundry)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.top, UjsSpacing.sm)

            if route == .laundry {
                PangguaiSection(tab: tab)
            } else {
                QuzhiWaterSection(tab: tab)
            }
        }
    }
}

private struct QuzhiWaterSection: View {
    let tab: UjsSession.AppTab
    @Environment(UjsSession.self) private var session
    @State private var uiState: WaterSessionUiState?
    @State private var accountState: QuzhiAccountState?
    @State private var bleScanResults: [BleAdvertisement] = []
    @State private var showLoginSheet = false
    @State private var showQrScanner = false
    @State private var showManualTools = false
    @State private var macInput = ""
    @State private var vendorOrderInput = ""
    @State private var vendorOrderSessionId: String?
    @State private var handledArchiveAlertOrderId: String?
    @State private var hapticCount = 0
    @State private var startDevice: String?
    @Namespace private var controls

    var body: some View {
        Group {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView()
                case .maintenance(let m):
                    UjsMaintenanceStateView(notice: m.notice)
                case .error(let err):
                    VStack(spacing: UjsSpacing.md) {
                        UjsErrorStateView(error: err.error) {
                            hapticCount += 1
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                        }
                        if !isQuzhiSignedIn {
                            Button {
                                showLoginSheet = true
                            } label: {
                                Text("登录趣智账号")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                        }
                    }
                case .idle(let idle):
                    ScrollView {
                        LazyVStack(spacing: UjsSpacing.lg) {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                Label("4G 云端控水", systemImage: "cloud.fill")
                                    .font(.title2.bold())
                                Text("正常联网无需蓝牙。弱网时可切换至蓝牙核对订单。")
                                    .font(.subheadline).foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)

                            QuzhiAccountSummaryCard(
                                accountState: accountState,
                                onOpenLogin: { showLoginSheet = true },
                                onRefreshAccount: {
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventRefreshAccount.shared)
                                },
                                onSignOut: {
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventSignOut.shared)
                                }
                            )

                            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                                Button {
                                    hapticCount += 1
                                    showQrScanner = true
                                } label: {
                                    Label("扫码绑定饮水机", systemImage: "qrcode.viewfinder")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                                }
                                .buttonStyle(.borderedProminent)
                                .buttonBorderShape(.capsule)

                                DisclosureGroup("其他绑定方式", isExpanded: $showManualTools) {
                                    VStack(alignment: .leading, spacing: UjsSpacing.md) {
                                        HStack(spacing: UjsSpacing.sm) {
                                            TextField("设备 MAC（如 C0:12:34:56:78:9A）", text: $macInput)
                                                .textInputAutocapitalization(.never)
                                                .autocorrectionDisabled()
                                                .monospacedDigit()
                                                .padding(UjsSpacing.md)
                                                .frame(minHeight: UjsTouchTarget.minimum)
                                                .background(
                                                    UjsSemanticColors.surfaceTertiary,
                                                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                                )

                                            Button {
                                                hapticCount += 1
                                                let trimmed = macInput.trimmingCharacters(in: .whitespacesAndNewlines)
                                                session.quzhiViewModel.onEvent(event: WaterSessionUiEventLookupDeviceByMac(macAddress: trimmed))
                                            } label: {
                                                Text("绑定")
                                                    .frame(minHeight: UjsTouchTarget.minimum)
                                            }
                                            .buttonStyle(.borderedProminent)
                                            .buttonBorderShape(.capsule)
                                            .disabled(macInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                                        }

                                        Button {
                                            hapticCount += 1
                                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventScanBleDevices.shared)
                                        } label: {
                                            Label("扫描附近蓝牙水控（弱网兜底）", systemImage: "antenna.radiowaves.left.and.right")
                                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                        }
                                        .buttonStyle(.bordered)
                                        .buttonBorderShape(.capsule)

                                        if !bleScanResults.isEmpty {
                                            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                                                Text("已发现附近设备（KLCXKJ-Water）")
                                                    .font(.subheadline.weight(.semibold))
                                                    .foregroundStyle(.tint)

                                                Text("注：iOS 蓝牙扫描返回系统设备 UUID，请优先扫码绑定或在机身确认 12 位 MAC。")
                                                    .font(.caption)
                                                    .foregroundStyle(.secondary)

                                                ForEach(bleScanResults, id: \.identifier) { adv in
                                                    HStack {
                                                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                                            Text(adv.name ?? "KLCXKJ-Water")
                                                                .font(.subheadline.weight(.medium))
                                                            Text("\(adv.identifier) · \(adv.rssi) dBm")
                                                                .font(.caption)
                                                                .monospacedDigit()
                                                                .foregroundStyle(.secondary)
                                                        }
                                                        Spacer()
                                                    }
                                                    .padding(UjsSpacing.md)
                                                    .background(
                                                        UjsSemanticColors.surfaceTertiary,
                                                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    .padding(.top, UjsSpacing.sm)
                                }
                            }
                            .padding(UjsSpacing.lg)
                            .background(
                                UjsSemanticColors.surfaceSecondary,
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )

                            if idle.devices.isEmpty {
                                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                    Label("暂无已保存饮水设备", systemImage: "drop")
                                        .font(.headline)
                                    Text("登录趣智账号后，扫描机身二维码绑定设备，再核对设备编号并开启出水。")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(UjsSpacing.lg)
                                .background(
                                    UjsSemanticColors.surfaceSecondary,
                                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                )
                            }

                            ForEach(idle.devices, id: \.deviceId) { device in
                                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                                    HStack {
                                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                            Text(device.name)
                                                .font(.headline)
                                            Text("设备编号：\(device.deviceId)")
                                                .font(.subheadline)
                                                .monospacedDigit()
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                        Button(role: .destructive) {
                                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventRemoveSavedDevice(deviceId: device.deviceId))
                                        } label: {
                                            Image(systemName: "trash")
                                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                                        }
                                        .accessibilityLabel("删除已保存设备")
                                    }

                                    Button {
                                        startDevice = device.deviceId
                                    } label: {
                                        Text("开启出水（4G 主通道）")
                                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                                    }
                                    .buttonStyle(.borderedProminent)
                                    .buttonBorderShape(.capsule)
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
                                statusText: "结算核对中 · 订单 \(maskWaterOrderId(reconciling.session.orderId))",
                                deviceId: reconciling.session.deviceId,
                                deviceName: reconciling.session.deviceName,
                                elapsedSeconds: reconciling.session.elapsedSeconds,
                                chargeFen: reconciling.session.chargeFen
                            )

                            let reason = reconciling.reason
                            let errorText = reconciling.error.map(domainErrorMessage)
                            let isChecking = reason == nil && errorText == nil

                            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                                Label(
                                    reason?.message ?? "存在未确认结算的控水订单",
                                    systemImage: "exclamationmark.triangle"
                                )
                                .font(.headline)
                                .foregroundStyle(UjsSemanticColors.dangerTint)

                                if isChecking {
                                    HStack(spacing: UjsSpacing.sm) {
                                        ProgressView()
                                        Text("正在向趣智核对订单状态与消费账单…")
                                            .font(.body)
                                            .foregroundStyle(.secondary)
                                    }
                                } else {
                                    if let errorText, errorText != reason?.message {
                                        Text(errorText)
                                            .font(.subheadline)
                                    }
                                    if let nextStep = reason?.nextStep {
                                        Text(nextStep)
                                            .font(.body)
                                            .foregroundStyle(.secondary)
                                    }
                                    if let error = reconciling.error, case .authExpired = onEnum(of: error) {
                                        Button {
                                            showLoginSheet = true
                                        } label: {
                                            Text("重新登录原趣智账号")
                                                .frame(minHeight: UjsTouchTarget.minimum)
                                        }
                                        .buttonStyle(.bordered)
                                        .buttonBorderShape(.capsule)
                                    }
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(UjsSpacing.lg)
                            .background(
                                UjsSemanticColors.warningTint.opacity(0.14),
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )

                            if reconciling.canBindOrder {
                                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                                    Label("输入趣智官方订单号核对", systemImage: "number.square")
                                        .font(.headline)

                                    Text("在趣智小程序「消费账单 → 查看账单」中找到本次记录的 7–32 位数字订单号，填入后可幂等绑定并核对结算。")
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)

                                    SecureField("7–32 位数字订单号", text: $vendorOrderInput)
                                        .keyboardType(.numberPad)
                                        .textInputAutocapitalization(.never)
                                        .autocorrectionDisabled()
                                        .monospacedDigit()
                                        .privacySensitive()
                                        .padding(UjsSpacing.md)
                                        .frame(minHeight: UjsTouchTarget.minimum)
                                        .background(
                                            UjsSemanticColors.surfaceTertiary,
                                            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                        )
                                        .onChange(of: vendorOrderInput) { _, next in
                                            let filtered = String(next.filter(\.isNumber).prefix(32))
                                            if filtered != next {
                                                vendorOrderInput = filtered
                                            }
                                        }

                                    if !vendorOrderInput.isEmpty {
                                        Text("已输入 \(vendorOrderInput.count) 位数字，提交或离开后自动清空")
                                            .font(.caption)
                                            .monospacedDigit()
                                            .foregroundStyle(.secondary)
                                    }

                                    Button {
                                        let submitted = vendorOrderInput
                                        vendorOrderInput = ""
                                        hapticCount += 1
                                        session.quzhiViewModel.onEvent(
                                            event: WaterSessionUiEventBindVendorOrder(
                                                orderId: reconciling.session.orderId,
                                                vendorOrderNo: submitted
                                            )
                                        )
                                    } label: {
                                        Text("绑定订单号并核对")
                                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.borderedProminent)
                                    .buttonBorderShape(.capsule)
                                    .disabled(vendorOrderInput.count < 7 || vendorOrderInput.count > 32)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(UjsSpacing.lg)
                                .background(
                                    UjsSemanticColors.surfaceSecondary,
                                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                )
                            }

                            if reconciling.canArchive {
                                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                                    Label("无法自动匹配时的人工处理", systemImage: "archivebox")
                                        .font(.headline)

                                    Text("订单已超过 15 分钟且当前确认设备空闲、未查到消费账单。若您已在趣智官方小程序确认停水并完成结算，可归档本次未匹配记录。")
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)

                                    Button(role: .destructive) {
                                        hapticCount += 1
                                        session.quzhiViewModel.onEvent(
                                            event: WaterSessionUiEventRequestArchive(
                                                orderId: reconciling.session.orderId
                                            )
                                        )
                                    } label: {
                                        Text("我已在趣智确认完成，归档记录")
                                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(UjsSpacing.lg)
                                .background(
                                    UjsSemanticColors.surfaceSecondary,
                                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                )
                            }
                        }
                        .padding(UjsSpacing.lg)
                    }
                    .scrollDismissesKeyboard(.interactively)
                    .ujsBottomBar {
                        UjsGlassContainer(spacing: UjsSpacing.sm) {
                            VStack(spacing: UjsSpacing.sm) {
                                Button {
                                    hapticCount += 1
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                                } label: {
                                    Text("立即核对未结算订单")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                                }
                                .ujsGlassButton(prominent: true, tint: UjsSemanticColors.warningTint)
                                .ujsGlassEffectID("reconcile", in: controls)

                                Button {
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventSwitchToBleFallback.shared)
                                } label: {
                                    Text("切换至 BLE 弱网兜底核对")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                }
                                .ujsGlassButton(prominent: false)
                                .ujsGlassEffectID("ble", in: controls)
                            }
                            .padding(.horizontal, UjsSpacing.lg)
                            .padding(.vertical, UjsSpacing.sm)
                        }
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
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(UjsSpacing.lg)
                            .background(
                                UjsSemanticColors.warningTint.opacity(0.14),
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                        }
                        .padding(UjsSpacing.lg)
                    }
                    .ujsBottomBar {
                        UjsGlassContainer(spacing: UjsSpacing.sm) {
                            VStack(spacing: UjsSpacing.sm) {
                                Button {
                                    hapticCount += 1
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventSwitchToBleFallback.shared)
                                } label: {
                                    Text("开启/授权后继续核对订单")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                                }
                                .ujsGlassButton(prominent: true)
                                .ujsGlassEffectID("permissions", in: controls)

                                Button {
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                                } label: {
                                    Text("暂用 4G 云端核对")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                }
                                .ujsGlassButton(prominent: false)
                                .ujsGlassEffectID("cloud", in: controls)
                            }
                            .padding(.horizontal, UjsSpacing.lg)
                            .padding(.vertical, UjsSpacing.sm)
                        }
                    }

                case .settled(let settled):
                    ScrollView {
                        VStack(spacing: UjsSpacing.lg) {
                            WaterChannelHeaderCard(
                                channel: settled.session.channel,
                                statusText: "已结算 · \(formatWaterCharge(settled.session.chargeFen))（\(stopTriggerTitle(settled.session.stopTrigger))）",
                                deviceId: settled.session.deviceId,
                                deviceName: settled.session.deviceName,
                                elapsedSeconds: settled.session.elapsedSeconds,
                                chargeFen: settled.session.chargeFen
                            )

                            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                                Label(
                                    settled.session.chargeFen == 0 ? "已确认停水回执，本次费用 ¥0.00" : "已确认权威回执并完成结算",
                                    systemImage: "checkmark.seal.fill"
                                )
                                .font(.headline)
                                .foregroundStyle(UjsSemanticColors.successTint)
                                Text("订单号：\(maskWaterOrderId(settled.session.orderId))")
                                    .font(.subheadline)
                                    .monospacedDigit()
                                    .privacySensitive()
                                    .foregroundStyle(.secondary)
                                if settled.session.chargeFen == 0 {
                                    Button {
                                        hapticCount += 1
                                        session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                                    } label: {
                                        Text("再次核对账单")
                                            .frame(minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(UjsSpacing.lg)
                            .background(
                                UjsSemanticColors.successTint.opacity(0.14),
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                        }
                        .padding(UjsSpacing.lg)
                    }
                    .ujsBottomBar {
                        UjsGlassContainer(spacing: UjsSpacing.sm) {
                            VStack(spacing: UjsSpacing.sm) {
                                Button {
                                    startDevice = settled.session.deviceId
                                } label: {
                                    Text("再次使用当前设备")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                                }
                                .ujsGlassButton(prominent: true)
                                .ujsGlassEffectID("reuse", in: controls)

                                Button {
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventDismissSettled.shared)
                                } label: {
                                    Text("返回设备列表")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                }
                                .ujsGlassButton(prominent: false)
                                .ujsGlassEffectID("list", in: controls)
                            }
                            .padding(.horizontal, UjsSpacing.lg)
                            .padding(.vertical, UjsSpacing.sm)
                        }
                    }
                }
            } else {
                UjsLoadingSkeletonView()
            }
        }
        .sheet(isPresented: Binding(get: { startDevice != nil }, set: { if !$0 { startDevice = nil } })) {
            if let device = startDevice {
                WaterStartConfirmation(device: device) {
                    guard startDevice == device, let state = uiState else { return }
                    startDevice = nil
                    switch onEnum(of: state) {
                    case .idle(let value) where value.devices.contains(where: { $0.deviceId == device }): break
                    case .settled(let value) where value.session.deviceId == device: break
                    default: return
                    }
                    hapticCount += 1
                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventStart(deviceId: device))
                }
            }
        }
        .task {
            for await next in session.quzhiViewModel.state {
                guard !Task.isCancelled else { return }
                uiState = next
                if tab == .today, session.selectedTab == tab, session.requestedScanner == .water {
                    session.requestedScanner = nil
                    if case .idle = onEnum(of: next) { showQrScanner = true }
                }
                switch onEnum(of: next) {
                case .idle, .settled:
                    vendorOrderInput = ""
                    vendorOrderSessionId = nil
                    handledArchiveAlertOrderId = nil
                case .reconcilingUnsettled(let reconciling):
                    startDevice = nil
                    showQrScanner = false
                    if vendorOrderSessionId != reconciling.session.orderId || !reconciling.canBindOrder {
                        vendorOrderSessionId = reconciling.session.orderId
                        vendorOrderInput = ""
                    }
                    if !reconciling.archiveConfirmationRequested {
                        handledArchiveAlertOrderId = nil
                    }
                default:
                    startDevice = nil
                    showQrScanner = false
                    vendorOrderInput = ""
                    vendorOrderSessionId = nil
                    handledArchiveAlertOrderId = nil
                }
            }
        }
        .task {
            for await nextAccount in session.quzhiViewModel.accountState {
                accountState = nextAccount
                if case .signedIn = onEnum(of: nextAccount) {
                    showLoginSheet = false
                }
            }
        }
        .task {
            for await results in session.quzhiViewModel.bleScanResults {
                bleScanResults = results
            }
        }
        .sheet(isPresented: $showLoginSheet) {
            QuzhiLoginSheetView(
                accountState: accountState,
                onRequestSmsCode: { phone in
                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventRequestSmsCode(phone: phone))
                },
                onLoginWithSms: { phone, smsCode in
                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventLoginWithSms(phone: phone, smsCode: smsCode))
                },
                onLoginWithPassword: { phone, password in
                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventLogin(phone: phone, password: password))
                }
            )
        }
        .fullScreenCover(isPresented: $showQrScanner) {
            UjsQrScannerSheetView(
                title: "扫描饮水机二维码",
                hint: "请对准趣智饮水机机身二维码（支持 KLCXKJ-Water 水控贴纸或设备链接）。"
            ) { rawContent in
                session.quzhiViewModel.onEvent(event: WaterSessionUiEventBindDeviceByQr(qrContent: rawContent))
            }
        }
        .alert(
            "确认已在趣智小程序核实？",
            isPresented: Binding(
                get: { archivePendingSession != nil },
                set: { presented in
                    guard !presented, let pending = archivePendingSession else { return }
                    let orderId = pending.session.orderId
                    Task { @MainActor in
                        guard handledArchiveAlertOrderId != orderId,
                              archivePendingSession?.session.orderId == orderId else { return }
                        handledArchiveAlertOrderId = orderId
                        session.quzhiViewModel.onEvent(
                            event: WaterSessionUiEventConfirmArchive(
                                orderId: orderId,
                                officialVerified: false
                            )
                        )
                    }
                }
            ),
            presenting: archivePendingSession
        ) { pending in
            Button("已官方核实并归档", role: .destructive) {
                handledArchiveAlertOrderId = pending.session.orderId
                hapticCount += 1
                session.quzhiViewModel.onEvent(
                    event: WaterSessionUiEventConfirmArchive(
                        orderId: pending.session.orderId,
                        officialVerified: true
                    )
                )
            }
            Button("取消", role: .cancel) {
                handledArchiveAlertOrderId = pending.session.orderId
                session.quzhiViewModel.onEvent(
                    event: WaterSessionUiEventConfirmArchive(
                        orderId: pending.session.orderId,
                        officialVerified: false
                    )
                )
            }
        } message: { _ in
            Text("请确认您已在趣智官方小程序看到设备已停水、本次用水已结束且无未结费用。确认后将立即再次联机重查；若仍确认设备空闲且无匹配账单，将归档本次未匹配记录并返回设备列表。")
        }
        .onDisappear {
            vendorOrderInput = ""
        }
        .sensoryFeedback(.impact(weight: .medium), trigger: hapticCount)
    }

    private var archivePendingSession: WaterSessionUiStateReconcilingUnsettled? {
        guard let uiState,
              case .reconcilingUnsettled(let reconciling) = onEnum(of: uiState),
              reconciling.canArchive,
              reconciling.archiveConfirmationRequested else {
            return nil
        }
        return reconciling
    }

    private var isQuzhiSignedIn: Bool {
        guard let accountState else { return false }
        if case .signedIn = onEnum(of: accountState) {
            return true
        }
        return false
    }
}

private struct QuzhiAccountSummaryCard: View {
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

private struct QuzhiLoginSheetView: View {
    enum LoginMethod: Int, CaseIterable {
        case sms
        case password

        var title: String {
            switch self {
            case .sms: return "短信登录（推荐）"
            case .password: return "密码登录"
            }
        }
    }

    @Environment(\.dismiss) private var dismiss
    let accountState: QuzhiAccountState?
    let onRequestSmsCode: (String) -> Void
    let onLoginWithSms: (String, String) -> Void
    let onLoginWithPassword: (String, String) -> Void

    @State private var method: LoginMethod = .sms
    @State private var phone = ""
    @State private var smsCode = ""
    @State private var password = ""
    @State private var cooldownSeconds = 0

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("登录方式", selection: $method) {
                        ForEach(LoginMethod.allCases, id: \.self) { option in
                            Text(option.title).tag(option)
                        }
                    }
                    .pickerStyle(.segmented)
                }

                if let accountState {
                    switch onEnum(of: accountState) {
                    case .smsCodeSent(let sent):
                        Section {
                            Label("验证码已发送至 \(sent.maskedPhone)", systemImage: "checkmark.circle.fill")
                                .foregroundStyle(UjsSemanticColors.successTint)
                                .monospacedDigit()
                        }
                    case .error(let err):
                        Section {
                            Text(domainErrorMessage(err.error))
                                .foregroundStyle(UjsSemanticColors.dangerTint)
                        }
                    default:
                        EmptyView()
                    }
                }

                Section("趣智账号") {
                    TextField("11 位绑定手机号", text: $phone)
                        .keyboardType(.phonePad)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .monospacedDigit()
                        .onChange(of: phone) { _, next in
                            let filtered = String(next.filter(\.isNumber).prefix(11))
                            if filtered != next {
                                phone = filtered
                            }
                        }

                    if method == .sms {
                        HStack(spacing: UjsSpacing.sm) {
                            TextField("6 位短信验证码", text: $smsCode)
                                .keyboardType(.numberPad)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .monospacedDigit()
                                .onChange(of: smsCode) { _, next in
                                    let filtered = String(next.filter(\.isNumber).prefix(6))
                                    if filtered != next {
                                        smsCode = filtered
                                    }
                                }

                            Button {
                                cooldownSeconds = 60
                                onRequestSmsCode(trimmedPhone)
                            } label: {
                                Text(cooldownSeconds > 0 ? "\(cooldownSeconds)s" : "获取验证码")
                                    .monospacedDigit()
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                            .disabled(!isPhoneValid || cooldownSeconds > 0)
                        }
                    } else {
                        SecureField("趣智密码", text: $password)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }
                }

                Section {
                    if method == .sms {
                        Button {
                            onLoginWithSms(trimmedPhone, smsCode.trimmingCharacters(in: .whitespacesAndNewlines))
                        } label: {
                            Text("验证码登录")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .disabled(!isPhoneValid || smsCode.trimmingCharacters(in: .whitespacesAndNewlines).count < 4)
                    } else {
                        Button {
                            let submittedPassword = password
                            password = ""
                            onLoginWithPassword(trimmedPhone, submittedPassword)
                        } label: {
                            Text("登录趣智")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .disabled(!isPhoneValid || password.isEmpty)
                    }
                } footer: {
                    Text("凭据仅经由系统 Keychain 加密保存在 QUZHI 命名空间，与校内认证及胖乖生活完全隔离。")
                }
            }
            .navigationTitle("登录趣智校园")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
            }
            .task(id: cooldownSeconds) {
                guard cooldownSeconds > 0 else { return }
                try? await Task.sleep(for: .seconds(1))
                if !Task.isCancelled && cooldownSeconds > 0 {
                    cooldownSeconds -= 1
                }
            }
        }
    }

    private var trimmedPhone: String {
        phone.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var isPhoneValid: Bool {
        trimmedPhone.count == 11 && trimmedPhone.allSatisfy(\.isNumber)
    }
}

private struct WaterStartConfirmation: View {
    @Environment(\.dismiss) private var dismiss
    let device: String
    let confirm: () -> Void
    @State private var submitted = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                Label("确认开启出水", systemImage: "drop.fill").font(.title2.bold())
                Text("设备编号：\(device)").font(.headline).monospacedDigit()
                Text("请核对机身编号，并将容器放在出水口下。出水后可在 App 内停水，也可按机身停止键。")
                    .foregroundStyle(.secondary)
                Button {
                    guard !submitted else { return }
                    submitted = true
                    confirm()
                } label: {
                    Text("确认出水 · 4G 云端").frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                }
                .disabled(submitted)
                .buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                Button(role: .cancel) { dismiss() } label: {
                    Text("取消").frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
            }
            .padding(UjsSpacing.xl)
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

private struct WaterChannelHeaderCard: View {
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
            Text(formatWaterDuration(elapsedSeconds)).font(.largeTitle.bold()).monospacedDigit()
        }
    }

    private var charge: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text("用水费用").font(.caption).foregroundStyle(.secondary)
            Text(formatWaterCharge(chargeFen)).font(.title.bold()).monospacedDigit()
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

private struct ActiveWaterView: View {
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
                WaterChannelHeaderCard(
                    channel: session.channel,
                    statusText: "\(title) · 订单 \(maskWaterOrderId(session.orderId))",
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

private struct PangguaiSection: View {
    let tab: UjsSession.AppTab

    private enum Sheet: Hashable, Identifiable {
        case login, device(String), reminder(String), catalog, payment
        var id: Self { self }
    }

    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    @Environment(\.openURL) private var openURL
    @State private var uiState: PangguaiUiState?
    @State private var authState: PangguaiAuthState?
    @State private var sheet: Sheet?
    @State private var showQrScanner = false
    @State private var waitingForScannerDismiss = false

    private var viewModel: PangguaiViewModel { session.pangguaiViewModel }

    private var signedIn: Bool {
        guard let authState, case .signedIn = onEnum(of: authState) else { return false }
        return true
    }

    private var catalog: LaundryCatalog? {
        guard let uiState, case .content(let content) = onEnum(of: uiState) else { return nil }
        return content.catalog
    }

    private var payment: WasherCheckout? {
        guard let uiState, case .content(let content) = onEnum(of: uiState) else { return nil }
        return content.payment
    }

    // The scanner delivers its result before the full-screen dismissal finishes.
    private var scannerActive: Bool { showQrScanner || waitingForScannerDismiss }

    private var presentedSheet: Sheet? {
        guard !scannerActive else { return nil }
        if let sheet { return sheet }
        guard session.selectedTab == tab, session.visibleService == .laundry else { return nil }
        if payment != nil { return .payment }
        if catalog != nil { return .catalog }
        return nil
    }

    private var sheetBinding: Binding<Sheet?> {
        Binding(get: { presentedSheet }, set: { destination in
            guard destination == nil else { return }
            if presentedSheet == .payment, let payment {
                viewModel.onEvent(event: PangguaiUiEventDismissCheckout(checkout: payment))
            } else if presentedSheet == .catalog {
                viewModel.onEvent(event: PangguaiUiEventCloseCatalog.shared)
            } else {
                sheet = nil
            }
        })
    }

    var body: some View {
        Group {
            if let uiState {
                switch onEnum(of: uiState) {
                case .loading:
                    UjsLoadingSkeletonView()
                case .empty:
                    emptyState
                case .error(let failure):
                    VStack(spacing: UjsSpacing.sm) {
                        UjsErrorStateView(error: failure.error, onRetry: refresh)
                        Button { sheet = .login } label: {
                            Text("短信登录胖乖生活").frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }
                case .maintenance(let state):
                    UjsMaintenanceStateView(notice: state.notice)
                case .content(let content):
                    deviceList(content)
                }
            } else {
                UjsLoadingSkeletonView()
            }
        }
        .safeAreaInset(edge: .bottom) {
            if let issue = session.pangguaiNotifications.issue {
                PangguaiNotificationNotice(issue: issue, retry: session.pangguaiNotifications.retry)
                    .padding(.horizontal, UjsSpacing.lg)
                    .background(UjsSemanticColors.surfaceSecondary)
            }
        }
        .task {
            for await next in viewModel.state {
                guard !Task.isCancelled else { return }
                uiState = next
                if tab == .today, session.selectedTab == tab, session.requestedScanner == .laundry {
                    session.requestedScanner = nil
                    if case .content = onEnum(of: next) { showQrScanner = true }
                }
                if case .maintenance = onEnum(of: next) {
                    sheet = nil
                    showQrScanner = false
                }
            }
        }
        .task {
            for await next in viewModel.authState {
                guard !Task.isCancelled else { return }
                authState = next
                if sheet == .login, case .signedIn = onEnum(of: next) { sheet = nil }
            }
        }
        .onChange(of: presentedSheet != nil || scannerActive, initial: true) { _, presented in
            if presented { dashboard.laundrySheets.insert(tab) }
            else { dashboard.laundrySheets.remove(tab) }
        }
        .onDisappear {
            if !scannerActive, presentedSheet != .catalog, presentedSheet != .payment { dashboard.laundrySheets.remove(tab) }
        }
        .sheet(item: sheetBinding) { destination in
            switch destination {
            case .payment:
                if let payment {
                    PangguaiCheckoutView(checkout: payment) { event in
                        viewModel.onEvent(event: event)
                    }
                }
            case .catalog:
                if let catalog {
                    PangguaiCatalogView(catalog: catalog, openInAlipay: openInAlipay)
                }
            case .login:
                PangguaiSmsLoginSheetView(
                    authState: authState,
                    onSendCode: { phone in
                        viewModel.onEvent(event: PangguaiUiEventSendSmsCode(phone: phone))
                    },
                    onVerifyLogin: { phone, code in
                        viewModel.onEvent(event: PangguaiUiEventVerifySmsLogin(phone: phone, code: code))
                    }
                )
            case .device(let id), .reminder(let id):
                if let uiState, case .content(let content) = onEnum(of: uiState),
                   let device = content.devices.first(where: { $0.deviceId == id }) {
                    if case .reminder = destination {
                        PangguaiReminderEditor(device: device)
                    } else {
                        PangguaiDeviceEditor(device: device, devices: content.devices)
                    }
                } else {
                    ContentUnavailableView("设备已不在列表中", systemImage: "questionmark.folder")
                }
            }
        }
        .fullScreenCover(isPresented: $showQrScanner, onDismiss: { waitingForScannerDismiss = false }) {
            UjsQrScannerSheetView(
                title: "添加胖乖生活设备",
                hint: "对准机身二维码即可识别添加设备。"
            ) { rawContent in
                guard showQrScanner else { return }
                viewModel.onEvent(event: PangguaiUiEventBindDeviceByQr(qrContent: rawContent))
            }
            .onAppear { waitingForScannerDismiss = true }
        }
    }

    private var emptyState: some View {
        VStack(spacing: UjsSpacing.sm) {
            UjsEmptyStateView(
                systemImage: "qrcode.viewfinder",
                title: "添加胖乖生活设备",
                description: "短信登录后，扫描机身二维码，查看设备状态并设置排队或取衣提醒。",
                actionTitle: "短信登录胖乖生活"
            ) { sheet = .login }
            Button(action: refresh) {
                Label("刷新设备列表", systemImage: "arrow.clockwise")
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            #if DEBUG
            Button("加载示例设备") {
                viewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .content))
            }
            #endif
        }
    }

    private func deviceList(_ content: PangguaiUiStateContent) -> some View {
        List {
            if let pending = content.pendingPayment {
                Section {
                    HStack(spacing: UjsSpacing.md) {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("有待支付订单")
                                .font(.headline)
                                .foregroundStyle(UjsSemanticColors.warningTint)
                            Text("\(pending.priceText) · \(pending.deviceName)")
                                .font(.subheadline)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        Spacer(minLength: 0)
                        Button {
                            viewModel.onEvent(event: PangguaiUiEventOpenPayment.shared)
                        } label: {
                            Text("去处理").frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton()
                    }
                }
            }

            Section {
                HStack(spacing: UjsSpacing.sm) {
                    Button { showQrScanner = true } label: {
                        Label("扫码添加", systemImage: "qrcode.viewfinder")
                            .font(.headline)
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    Spacer(minLength: 0)
                    Button(action: refresh) {
                        Group {
                            if content.isRefreshing { ProgressView() }
                            else { Image(systemName: "arrow.clockwise") }
                        }
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(content.isRefreshing)
                    .accessibilityLabel(content.isRefreshing ? "正在刷新" : "刷新设备状态")
                    accountMenu(balance: content.balanceText)
                }
                .buttonStyle(.borderless)

                if signedIn, content.catalog == nil, let handoff = content.handoff {
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        Text(handoff.deviceName).font(.headline)
                        Text("点击可直接跳转支付宝打开该设备。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        Button { openInAlipay(handoff) } label: {
                            Label("用支付宝打开机身码", systemImage: "arrow.up.right.square")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton()
                    }
                }

                if content.isOfflineCached || !(content.inlineNotice ?? "").isEmpty {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        if content.isOfflineCached {
                            Label("当前显示缓存数据", systemImage: "wifi.slash")
                                .foregroundStyle(UjsSemanticColors.warningTint)
                        }
                        if let notice = content.inlineNotice, !notice.isEmpty {
                            Text(notice).foregroundStyle(.secondary)
                        }
                    }
                    .font(.footnote)
                }
            }

            let timed = content.devices.filter { $0.reminder != nil }
            let remaining = content.devices.filter { $0.reminder == nil }
            if !timed.isEmpty {
                Section("正在提醒") { rows(timed) }
            }
            if !remaining.isEmpty || content.devices.isEmpty {
                Section("我的设备") {
                    if content.devices.isEmpty {
                        ContentUnavailableView(
                            "还没有设备", systemImage: "qrcode",
                            description: Text("扫码添加设备，或下拉刷新最近使用的设备。")
                        )
                    } else {
                        rows(remaining)
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .refreshable { await MainActor.run { refresh() } }
    }

    private func openInAlipay(_ handoff: PangguaiHandoff) {
        let report: @MainActor @Sendable (Bool) -> Void = { [viewModel] opened in
            viewModel.onEvent(event: PangguaiUiEventHandoffResult(handoff: handoff, opened: opened))
        }
        guard let value = handoff.takeLaunchUri(), let url = URL(string: value), url.scheme != nil else {
            report(false)
            return
        }
        openURL(url) { accepted in
            Task { @MainActor in report(accepted) }
        }
    }

    private func rows(_ devices: [LaundryDeviceSummary]) -> some View {
        ForEach(devices, id: \.deviceId) { device in
            PangguaiDeviceRow(
                device: device,
                signedIn: signedIn,
                edit: { sheet = .device(device.deviceId) },
                setReminder: { sheet = .reminder(device.deviceId) }
            )
        }
    }

    @ViewBuilder
    private func accountMenu(balance: String?) -> some View {
        if signedIn {
            Menu {
                Button("退出胖乖账号", systemImage: "rectangle.portrait.and.arrow.right", role: .destructive) {
                    viewModel.onEvent(event: PangguaiUiEventSignOut.shared)
                }
            } label: {
                Label(balance.map { "¥\($0)" } ?? "账号", systemImage: "person.crop.circle")
                    .monospacedDigit()
                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
            }
            .accessibilityLabel(balance.map { "胖乖账号，余额 \($0) 元" } ?? "胖乖账号")
        } else {
            Button { sheet = .login } label: {
                Text("登录").frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
            }
        }
    }

    private func refresh() {
        viewModel.onEvent(event: PangguaiUiEventRefresh.shared)
    }
}

private struct PangguaiSmsLoginSheetView: View {
    @Environment(\.dismiss) private var dismiss
    let authState: PangguaiAuthState?
    let onSendCode: (String) -> Void
    let onVerifyLogin: (String, String) -> Void

    @State private var phone = ""
    @State private var smsCode = ""

    var body: some View {
        NavigationStack {
            Form {
                if let authState {
                    switch onEnum(of: authState) {
                    case .codeSent:
                        Section {
                            Text("短信验证码已发送，请查收并输入。")
                                .foregroundStyle(.tint)
                        }
                    case .error(let err):
                        Section {
                            Text(domainErrorMessage(err.error))
                                .foregroundStyle(UjsSemanticColors.dangerTint)
                        }
                    default:
                        EmptyView()
                    }
                }

                Section("胖乖账号") {
                    HStack {
                        TextField("手机号", text: $phone)
                            .keyboardType(.phonePad)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .monospacedDigit()

                        Button {
                            onSendCode(phone.trimmingCharacters(in: .whitespacesAndNewlines))
                        } label: {
                            Text("发验证码")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .disabled(phone.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }

                    TextField("短信验证码", text: $smsCode)
                        .keyboardType(.numberPad)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .monospacedDigit()
                }

                Section {
                    Button {
                        let cleanPhone = phone.trimmingCharacters(in: .whitespacesAndNewlines)
                        let cleanCode = smsCode.trimmingCharacters(in: .whitespacesAndNewlines)
                        smsCode = ""
                        onVerifyLogin(cleanPhone, cleanCode)
                    } label: {
                        Text("确认登录胖乖")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(
                        phone.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                        smsCode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    )
                } footer: {
                    Text("验证码仅用于登录胖乖生活，不会保存。登录凭证加密保存在本机。")
                }
            }
            .navigationTitle("胖乖生活短信登录")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
            }
        }
    }
}

func formatWaterDuration(_ seconds: Int64) -> String {
    let safe = max(0, seconds)
    let mins = safe / 60
    let secs = safe % 60
    return String(format: "%02lld:%02lld", mins, secs)
}

func formatWaterCharge(_ chargeFen: Int64) -> String {
    let safe = max(0, chargeFen)
    return String(format: "¥%lld.%02lld", safe / 100, safe % 100)
}

func maskWaterOrderId(_ orderId: String) -> String {
    let clean = orderId.trimmingCharacters(in: .whitespacesAndNewlines)
    return clean.count > 4 ? "••••\(clean.suffix(4))" : "••••"
}

private func stopTriggerTitle(_ trigger: WaterStopTrigger) -> String {
    switch trigger {
    case .appButton: return "App 按钮停水"
    case .devicePhysicalButton: return "机身物理按键停水"
    case .unknown: return "未知停水来源"
    }
}
