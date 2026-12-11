import SwiftUI
import UIKit
import WebKit
@preconcurrency import UJSBoxShared

private enum DeveloperTab: String, CaseIterable, Identifiable {
    case logs = "运行日志"
    case busCatalog = "公交标注"
    case presets = "状态与熔断"

    var id: String { rawValue }
}

struct RootTabView: View {
    @Environment(UjsSession.self) private var session
    @AppStorage("ujs_developer_mode_enabled") private var developerModeEnabled = true
    @State private var showDevSheet = false
    @State private var showAuthSheet = false
    @State private var hasObservedCacheScope = false
    @State private var previousCacheScope: String?

    var body: some View {
        @Bindable var bindableSession = session

        TabView(selection: $bindableSession.selectedTab) {
            NavigationStack {
                AcademicTabView()
                    .navigationTitle("课表")
                    .toolbar {
                        authToolbarItem
                        developerToolbarItem
                    }
            }
            .tabItem {
                Label("课表", systemImage: "calendar")
            }
            .tag(UjsSession.AppTab.academic)

            NavigationStack {
                PortalTabView()
                    .navigationTitle("门户")
                    .toolbar {
                        authToolbarItem
                        developerToolbarItem
                    }
            }
            .tabItem {
                Label("门户", systemImage: "square.grid.2x2")
            }
            .tag(UjsSession.AppTab.portal)

            NavigationStack {
                LifeTabView()
                    .navigationTitle("生活")
                    .toolbar { developerToolbarItem }
            }
            .tabItem {
                Label("生活", systemImage: "drop.fill")
            }
            .tag(UjsSession.AppTab.life)

            NavigationStack {
                BusTabView()
                    .navigationTitle("公交")
                    .toolbar { developerToolbarItem }
            }
            .tabItem {
                Label("公交", systemImage: "bus")
            }
            .tag(UjsSession.AppTab.bus)
        }
        .task {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
        }
        .task {
            for await nextScope in session.container.campusSessionClient.cacheScope {
                let scopeChanged = hasObservedCacheScope && previousCacheScope != nextScope
                let signedOutAtLaunch = !hasObservedCacheScope && nextScope == nil
                if scopeChanged || signedOutAtLaunch {
                    session.portalViewModel.onEvent(event: PortalUiEventDismissLaunchPlan.shared)
                    await WKWebsiteDataStore.default().removeData(
                        ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
                        modifiedSince: .distantPast
                    )
                }
                hasObservedCacheScope = true
                previousCacheScope = nextScope
            }
        }
        .sheet(isPresented: $showAuthSheet) {
            CampusAuthSheetView()
                .environment(session)
        }
        .sheet(isPresented: $showDevSheet, onDismiss: {
            session.busViewModel.onEvent(event: BusUiEventClearCatalogFeedback.shared)
        }) {
            DeveloperModeSheetView(
                developerModeEnabled: $developerModeEnabled,
                onOpenAuthSheet: {
                    showDevSheet = false
                    showAuthSheet = true
                }
            )
            .environment(session)
        }
    }

    @ToolbarContentBuilder
    private var authToolbarItem: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button("校内账号", systemImage: "person") {
                showAuthSheet = true
            }
            .simultaneousGesture(
                LongPressGesture(minimumDuration: 2.0).onEnded { _ in
                    if !developerModeEnabled {
                        developerModeEnabled = true
                        showDevSheet = true
                    }
                }
            )
        }
    }

    @ToolbarContentBuilder
    private var developerToolbarItem: some ToolbarContent {
        if developerModeEnabled {
            ToolbarItem(placement: .topBarTrailing) {
                Button("开发者模式", systemImage: "slider.horizontal.3") {
                    showDevSheet = true
                }
            }
        }
    }
}

private struct DeveloperModeSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session
    @Binding var developerModeEnabled: Bool
    let onOpenAuthSheet: () -> Void

    @State private var activeTab: DeveloperTab = .logs
    @State private var logEntries: [DiagnosticLogEntry] = []
    @State private var isCustomBus = false
    @State private var catalogFeedback: String?
    @State private var clipboardFeedback: String?
    @State private var busJsonInput = ""
    @State private var maintenanceStates: [ModuleId: Bool] = [:]

    var body: some View {
        NavigationStack {
            VStack(spacing: UjsSpacing.sm) {
                Picker("开发者模块", selection: $activeTab) {
                    ForEach(DeveloperTab.allCases) { tab in
                        Text(tab.rawValue).tag(tab)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.top, UjsSpacing.sm)

                switch activeTab {
                case .logs:
                    logsForm
                case .busCatalog:
                    busCatalogForm
                case .presets:
                    presetsForm
                }
            }
            .navigationTitle("开发者模式")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        session.busViewModel.onEvent(event: BusUiEventClearCatalogFeedback.shared)
                        dismiss()
                    }
                }
            }
        }
        .task {
            for await entries in session.container.diagnosticLogStore.entries {
                logEntries = entries
            }
        }
        .task {
            for await busState in session.busViewModel.state {
                if case .content(let content) = onEnum(of: busState) {
                    isCustomBus = content.isCustomCatalog
                }
            }
        }
        .task {
            for await msg in session.busViewModel.catalogFeedback {
                catalogFeedback = msg
            }
        }
        .task {
            for await snap in session.container.remoteConfigStore.snapshot {
                var next: [ModuleId: Bool] = [:]
                for mod in snap.modules {
                    if case .maintenance = onEnum(of: mod.availability) {
                        next[mod.moduleId] = true
                    } else {
                        next[mod.moduleId] = false
                    }
                }
                maintenanceStates = next
            }
        }
    }

    private var logsForm: some View {
        Form {
            Section("快捷联调触发") {
                presetRow(items: [
                    ("刷新教务", { session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared) }),
                    ("校验校内会话", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared) }),
                    ("刷新门户", { session.portalViewModel.onEvent(event: PortalUiEventRefresh.shared) }),
                    ("刷新公交", { session.busViewModel.onEvent(event: BusUiEventRefresh.shared) }),
                ])
            }

            Section {
                HStack(spacing: UjsSpacing.sm) {
                    Button {
                        let exported = session.container.diagnosticLogStore.exportText()
                        if exported.isEmpty {
                            clipboardFeedback = "当前暂无可复制日志"
                        } else {
                            UIPasteboard.general.string = exported
                            clipboardFeedback = "已复制 \(logEntries.count) 条脱敏运行日志"
                        }
                    } label: {
                        Text("复制全部 (\(logEntries.count))")
                            .monospacedDigit()
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)

                    Button(role: .destructive) {
                        session.container.diagnosticLogStore.clear()
                        clipboardFeedback = "已清空内存诊断日志"
                    } label: {
                        Text("清空日志")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                }

                if let clipboardFeedback {
                    Text(clipboardFeedback)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            } footer: {
                Text("安全脱敏策略：仅记录请求方法、通道、域名路径、HTTP 状态与解析键名，严禁保存 Cookie、密码、票据或个人隐私。")
            }

            Section("脱敏运行日志") {
                if logEntries.isEmpty {
                    Text("暂无运行日志。点击上方快捷按钮或切换到各页面触发请求后，将实时显示在这里。")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(logEntries.reversed(), id: \.id) { entry in
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            HStack {
                                Text("[\(entry.level.name)] \(entry.tag)")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(logLevelColor(entry.level))
                                Spacer()
                                Text(Self.formatLogTimestamp(entry.timestampEpochMillis))
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            Text(entry.message)
                                .font(.caption.monospaced())
                                .foregroundStyle(.primary)
                                .textSelection(.enabled)
                        }
                        .padding(.vertical, UjsSpacing.xs)
                    }
                }
            }
        }
    }

    private var busCatalogForm: some View {
        Form {
            Section {
                LabeledContent("当前数据源", value: isCustomBus ? "自定义标注线路" : "内置默认校内目录")
                Text("在桌面浏览器打开 tools/bus-route-editor/index.html 拖动标注各站点与沿路折线，复制 JSON 后粘贴到下方导入。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            Section("导入桌面网页标注 JSON") {
                presetRow(items: [
                    ("粘贴剪贴板", {
                        if let text = UIPasteboard.general.string, !text.isEmpty {
                            busJsonInput = text
                            clipboardFeedback = "已从剪贴板粘贴 JSON（\(text.count) 字符）"
                        } else {
                            clipboardFeedback = "剪贴板为空"
                        }
                    }),
                    ("填入当前 JSON", {
                        busJsonInput = session.busViewModel.exportActiveCatalogJson()
                        clipboardFeedback = "已填入当前活动线路 JSON"
                    }),
                    ("复制当前 JSON", {
                        UIPasteboard.general.string = session.busViewModel.exportActiveCatalogJson()
                        clipboardFeedback = "已复制当前公交 JSON，可在桌面网页端导入修改"
                    }),
                ])

                TextEditor(text: $busJsonInput)
                    .font(.caption.monospaced())
                    .frame(minHeight: UjsSpacing.xxxl * 5)
                    .scrollContentBackground(.hidden)
                    .padding(UjsSpacing.sm)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )

                if let feedback = catalogFeedback ?? clipboardFeedback {
                    Text(feedback)
                        .font(.footnote)
                        .foregroundStyle(.tint)
                }

                HStack(spacing: UjsSpacing.sm) {
                    Button {
                        clipboardFeedback = nil
                        session.busViewModel.onEvent(event: BusUiEventImportCustomCatalog(rawJson: busJsonInput))
                    } label: {
                        Text("导入并应用")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(busJsonInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

                    Button(role: .destructive) {
                        clipboardFeedback = nil
                        session.busViewModel.onEvent(event: BusUiEventResetCustomCatalog.shared)
                    } label: {
                        Text("恢复默认线路")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                }
            }
        }
    }

    private var presetsForm: some View {
        Form {
            Section {
                Toggle("显示开发者模式入口", isOn: $developerModeEnabled)
                    .onChange(of: developerModeEnabled) { _, next in
                        if !next {
                            dismiss()
                        }
                    }
            } footer: {
                Text("当前默认开放；关闭后将隐藏右上角入口，长按「课表/门户」页左上角账号图标 2 秒可重新打开。")
            }

            Section("校内认证 (CampusAuth)") {
                presetRow(items: [
                    ("SignedOut", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .signedOut)) }),
                    ("SigningIn", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .signingIn)) }),
                    ("Captcha", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .captchaRequired)) }),
                    ("WebLogin", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .webLoginRequired)) }),
                    ("Authenticated", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .authenticated)) }),
                    ("VPN冲突", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .vpnConflict)) }),
                    ("Error", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDebugSetState(preset: .error)) }),
                ])
                Button(action: onOpenAuthSheet) {
                    Text("打开校内登录面板")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                }
            }

            Section("课表 (Academic)") {
                presetRow(items: [
                    ("Loading", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .loading)) }),
                    ("Empty", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .empty)) }),
                    ("Error", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .error)) }),
                    ("VPN冲突", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .vpnConflict)) }),
                    ("Content", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .content)) }),
                ])
            }

            Section("门户 (Portal)") {
                presetRow(items: [
                    ("Loading", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .loading)) }),
                    ("Empty", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .empty)) }),
                    ("Error", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .error)) }),
                    ("VPN冲突", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .vpnConflict)) }),
                    ("Content", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .content)) }),
                ])
            }

            Section("趣智控水 (Quzhi)") {
                presetRow(items: [
                    ("Loading", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .loading)) }),
                    ("Idle", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .idle)) }),
                    ("Starting", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .starting)) }),
                    ("Dispensing", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .dispensing)) }),
                    ("Stopping", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .stopping)) }),
                    ("Reconciling", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .reconciling)) }),
                    ("Settled", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .settled)) }),
                    ("BLE权限", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .blePermission)) }),
                    ("Error", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .error)) }),
                    ("Maintenance", { session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .maintenance)) }),
                ])
            }

            Section("胖乖洗衣 (Pangguai)") {
                presetRow(items: [
                    ("Loading", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .loading)) }),
                    ("Empty", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .empty)) }),
                    ("Error", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .error)) }),
                    ("Content", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .content)) }),
                ])
            }

            Section("实时公交 (Bus)") {
                presetRow(items: [
                    ("Loading", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .loading)) }),
                    ("Empty", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .empty)) }),
                    ("Error", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .error)) }),
                    ("Content", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .content)) }),
                ])
            }

            Section("远程熔断 Maintenance 切换") {
                maintenanceToggle(moduleId: .quzhi, label: "趣智饮水维护态")
                maintenanceToggle(moduleId: .pangguai, label: "胖乖洗衣维护态")
                maintenanceToggle(moduleId: .bus, label: "实时公交维护态")
            }
        }
    }

    private func logLevelColor(_ level: DiagnosticLogLevel) -> Color {
        if level == .error {
            return UjsSemanticColors.dangerTint
        } else if level == .warn {
            return UjsSemanticColors.warningTint
        }
        return Color.accentColor
    }

    private static func formatLogTimestamp(_ epochMillis: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(epochMillis) / 1000.0)
        let components = Calendar.current.dateComponents([.hour, .minute, .second], from: date)
        return String(
            format: "%02d:%02d:%02d",
            components.hour ?? 0,
            components.minute ?? 0,
            components.second ?? 0
        )
    }

    private func presetRow(items: [(String, () -> Void)]) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: UjsSpacing.sm) {
                ForEach(items, id: \.0) { title, action in
                    Button(action: action) {
                        Text(title)
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                }
            }
            .padding(.vertical, UjsSpacing.xs)
        }
    }

    private func maintenanceToggle(moduleId: ModuleId, label: String) -> some View {
        Toggle(label, isOn: Binding(
            get: { maintenanceStates[moduleId] ?? false },
            set: { enabled in
                maintenanceStates[moduleId] = enabled
                let override: ModuleAvailability? = enabled
                    ? ModuleAvailabilityMaintenance(
                        notice: MaintenanceNotice(
                            title: "\(moduleId.displayName)维护中",
                            message: "上游接口适配升级中，请暂时使用原版官方入口。",
                            originalServiceUrl: "https://www.ujs.edu.cn/"
                        )
                    )
                    : nil
                session.container.remoteConfigStore.setModuleAvailabilityOverride(
                    moduleId: moduleId,
                    availability: override
                )
            }
        ))
    }
}
