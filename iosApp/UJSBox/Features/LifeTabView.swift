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
    @State private var accountState: QuzhiAccountState?
    @State private var bleScanResults: [BleAdvertisement] = []
    @State private var showLoginSheet = false
    @State private var showQrScanner = false
    @State private var showManualTools = false
    @State private var macInput = ""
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
                        VStack(spacing: UjsSpacing.lg) {
                            WaterChannelHeaderCard(
                                channel: nil,
                                statusText: "4G 云端主通道就绪（蓝牙关闭不阻断出水）",
                                deviceId: idle.devices.first?.deviceId ?? "待选设备",
                                elapsedSeconds: 0,
                                chargeFen: 0
                            )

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
                                Text("扫码绑定饮水机")
                                    .font(.headline)

                                Button {
                                    hapticCount += 1
                                    showQrScanner = true
                                } label: {
                                    Label("扫码绑定饮水机", systemImage: "qrcode.viewfinder")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                                }
                                .ujsGlassButton(prominent: true)

                                DisclosureGroup("手动输入 MAC 或蓝牙检索", isExpanded: $showManualTools) {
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
                                    Text("暂无已保存饮水设备")
                                        .font(.headline)
                                    Text("使用步骤：① 短信或密码登录趣智账号 → ② 点击「扫码绑定饮水机」扫描机身二维码 → ③ 点击设备卡片「开启出水」（4G 主通道直控，弱网可切 BLE）。")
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
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventSwitchToBleFallback.shared)
                                } label: {
                                    Text("开启/授权后继续核对订单")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                                }
                                .ujsGlassButton(prominent: true)

                                Button {
                                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                                } label: {
                                    Text("暂用 4G 云端核对")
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

                            Button {
                                session.quzhiViewModel.onEvent(event: WaterSessionUiEventDismissSettled.shared)
                            } label: {
                                Text("返回设备列表")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: false)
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
        .sensoryFeedback(.impact(weight: .medium), trigger: hapticCount)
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
                            Text(signedIn.balanceText.map { "账户余额：¥\($0)" } ?? "点击刷新获取最新余额")
                                .font(.subheadline)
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
                    Text("凭据仅经由系统 Keychain 加密保存在 QUZHI 命名空间，与校内认证及胖乖洗衣完全隔离。")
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
                .monospacedDigit()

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
    @State private var authState: PangguaiAuthState?
    @State private var showSmsLoginSheet = false
    @State private var showQrScanner = false

    var body: some View {
        Group {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView()
                case .empty:
                    VStack(spacing: UjsSpacing.md) {
                        UjsEmptyStateView(
                            systemImage: "washer",
                            title: "暂无洗衣设备状态",
                            description: "使用独立胖乖账号短信登录后，可扫码绑定洗衣机并同步最近使用设备与余额。",
                            actionTitle: "短信登录胖乖账号"
                        ) {
                            showSmsLoginSheet = true
                        }

                        Button {
                            session.pangguaiViewModel.onEvent(event: PangguaiUiEventRefresh.shared)
                        } label: {
                            Text("刷新设备列表")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)

                        #if DEBUG
                        Button {
                            session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .content))
                        } label: {
                            Text("加载示例设备")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        #endif
                    }
                case .error(let err):
                    VStack(spacing: UjsSpacing.md) {
                        UjsErrorStateView(error: err.error) {
                            session.pangguaiViewModel.onEvent(event: PangguaiUiEventRefresh.shared)
                        }
                        Button {
                            showSmsLoginSheet = true
                        } label: {
                            Text("短信登录胖乖")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                    }
                case .maintenance(let m):
                    UjsMaintenanceStateView(notice: m.notice)
                case .content(let content):
                    List {
                        Section {
                            HStack {
                                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                    Text(isSignedIn ? "胖乖账号已登录" : "胖乖设备预览")
                                        .font(.headline)
                                    Text(content.balanceText.map { "余额 ¥\($0)" } ?? "余额未同步")
                                        .font(.subheadline)
                                        .monospacedDigit()
                                        .foregroundStyle(.tint)
                                }
                                Spacer()
                                Button {
                                    session.pangguaiViewModel.onEvent(event: PangguaiUiEventRefresh.shared)
                                } label: {
                                    Image(systemName: "arrow.clockwise")
                                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.borderless)
                                .accessibilityLabel("刷新胖乖设备")

                                if isSignedIn {
                                    Button {
                                        session.pangguaiViewModel.onEvent(event: PangguaiUiEventSignOut.shared)
                                    } label: {
                                        Text("退出")
                                            .frame(minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)
                                } else {
                                    Button {
                                        showSmsLoginSheet = true
                                    } label: {
                                        Text("登录")
                                            .frame(minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.borderedProminent)
                                    .buttonBorderShape(.capsule)
                                }
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)

                            if content.isOfflineCached || !(content.inlineNotice ?? "").isEmpty {
                                HStack(spacing: UjsSpacing.sm) {
                                    if content.isOfflineCached {
                                        Text("离线缓存")
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(UjsSemanticColors.warningTint)
                                    }
                                    Text(content.inlineNotice.flatMap { $0.isEmpty ? nil : $0 } ?? "正在展示上次缓存的洗衣设备。")
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }

                        Section {
                            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                                Button {
                                    showQrScanner = true
                                } label: {
                                    Label("扫码绑定胖乖设备", systemImage: "qrcode.viewfinder")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                }
                                .ujsGlassButton(prominent: true)

                                Text("使用步骤：① 短信登录胖乖账号 → ② 点击上方按钮扫描洗衣机/烘干机机身二维码 → ③ 实时查看空闲状态与剩余时长。")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }

                        Section("洗衣设备") {
                            if content.devices.isEmpty {
                                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                    Text("暂无已绑定或最近使用的设备")
                                        .font(.subheadline.weight(.medium))
                                    Text("点击上方「扫码绑定胖乖设备」扫描机身二维码，或下拉刷新同步记录。")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                .padding(.vertical, UjsSpacing.xs)
                            } else {
                                ForEach(content.devices, id: \.deviceId) { device in
                                    HStack {
                                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                            Text(device.name)
                                                .font(.headline)
                                            let meta = [
                                                device.available ? "空闲可用" : "运行中",
                                                device.categoryLabel,
                                                device.locationLabel,
                                            ].filter { !$0.isEmpty }.joined(separator: " · ")
                                            Text(meta)
                                                .font(.subheadline)
                                                .foregroundStyle(device.available ? AnyShapeStyle(.tint) : AnyShapeStyle(.secondary))
                                        }
                                        Spacer()
                                        Text(device.remainingMinutes.map { "剩余 \($0.intValue) 分钟" } ?? "可预约")
                                            .font(.subheadline.weight(.medium))
                                            .monospacedDigit()

                                        Button(role: .destructive) {
                                            session.pangguaiViewModel.onEvent(
                                                event: PangguaiUiEventRemoveSavedDevice(deviceId: device.deviceId)
                                            )
                                        } label: {
                                            Image(systemName: "trash")
                                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                                        }
                                        .buttonStyle(.borderless)
                                        .accessibilityLabel("移除已绑定设备")
                                    }
                                    .frame(minHeight: UjsTouchTarget.minimum)
                                }
                            }
                        }
                    }
                    .refreshable {
                        session.pangguaiViewModel.onEvent(event: PangguaiUiEventRefresh.shared)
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
        .task {
            for await nextAuth in session.pangguaiViewModel.authState {
                authState = nextAuth
                if case .signedIn = onEnum(of: nextAuth) {
                    showSmsLoginSheet = false
                }
            }
        }
        .sheet(isPresented: $showSmsLoginSheet) {
            PangguaiSmsLoginSheetView(
                authState: authState,
                onSendCode: { phone in
                    session.pangguaiViewModel.onEvent(event: PangguaiUiEventSendSmsCode(phone: phone))
                },
                onVerifyLogin: { phone, code in
                    session.pangguaiViewModel.onEvent(event: PangguaiUiEventVerifySmsLogin(phone: phone, code: code))
                }
            )
        }
        .fullScreenCover(isPresented: $showQrScanner) {
            UjsQrScannerSheetView(
                title: "扫描胖乖设备二维码",
                hint: "请对准胖乖生活洗衣机、烘干机或洗鞋机机身二维码。"
            ) { rawContent in
                session.pangguaiViewModel.onEvent(event: PangguaiUiEventBindDeviceByQr(qrContent: rawContent))
            }
        }
    }

    private var isSignedIn: Bool {
        guard let authState else { return false }
        if case .signedIn = onEnum(of: authState) {
            return true
        }
        return false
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
                    Text("凭据与令牌仅通过系统 Keychain 保存在 PANGGUAI 命名空间；由于胖乖接口要求服务商签名凭据，未注入签名凭据的公开构建无法拉取在线余额与设备。")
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
