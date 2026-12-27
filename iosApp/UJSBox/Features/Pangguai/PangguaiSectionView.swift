import SwiftUI
@preconcurrency import UJSBoxShared

struct PangguaiSectionView: View {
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
        .onChange(of: session.pendingLoginPromptService, initial: true) { _, target in
            guard target == .laundry else { return }
            session.pendingLoginPromptService = nil
            if let uiState, case .maintenance = onEnum(of: uiState) { return }
            if !signedIn { sheet = .login }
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
            UjsQrScannerSheetView(title: "扫一扫") { rawContent in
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
