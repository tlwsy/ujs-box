import SwiftUI
import UIKit
import WebKit
import WidgetKit
@preconcurrency import UJSBoxShared

#if DEBUG
private enum DeveloperTab: String, CaseIterable, Identifiable {
    case logs = "运行日志"
    case busCatalog = "公交调试"
    case presets = "状态与熔断"

    var id: String { rawValue }
}
#endif

struct RootTabView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.scenePhase) private var scenePhase
    #if DEBUG
    @AppStorage("ujs_developer_mode_enabled") private var diagnosticsEntryEnabled = true
    #else
    @AppStorage("ujs_diagnostics_entry_enabled") private var diagnosticsEntryEnabled = false
    #endif
    @AppStorage("ujs_academic_auto_live_activity") private var autoSyncCourseLiveActivity = false
    @State private var showDiagnosticsSheet = false
    @State private var showAuthSheet = false
    @State private var hasObservedCacheScope = false
    @State private var previousCacheScope: String?
    @State private var latestWidgetSnapshot: TimetableWidgetSnapshot?
    @State private var academicReminderReady = false
    @State private var latestTodaySummary: TodayScheduleSummary?
    @State private var latestAcademicTermLabel = "当前学期"

    var body: some View {
        @Bindable var bindableSession = session

        TabView(selection: $bindableSession.selectedTab) {
            NavigationStack {
                AcademicTabView(
                    hasLocalCampusScope: previousCacheScope != nil,
                    onOpenAuthSheet: { showAuthSheet = true }
                )
                    .navigationTitle("课表")
                    .toolbar {
                        authToolbarItem
                        diagnosticsToolbarItem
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
                        diagnosticsToolbarItem
                    }
            }
            .tabItem {
                Label("门户", systemImage: "square.grid.2x2")
            }
            .tag(UjsSession.AppTab.portal)

            NavigationStack {
                LifeTabView()
                    .navigationTitle("生活")
                    .toolbar { diagnosticsToolbarItem }
            }
            .tabItem {
                Label("生活", systemImage: "drop.fill")
            }
            .tag(UjsSession.AppTab.life)

            NavigationStack {
                BusTabView()
                    .navigationTitle("公交")
                    .toolbar { diagnosticsToolbarItem }
            }
            .tabItem {
                Label("公交", systemImage: "bus")
            }
            .tag(UjsSession.AppTab.bus)
        }
        .task {
            session.liveActivities.refreshTrackedIdsFromSystem()
            for await waterState in session.quzhiViewModel.state {
                guard !Task.isCancelled else { return }
                session.liveActivities.syncWaterState(waterState)
            }
        }
        .task {
            for await plan in session.pangguaiViewModel.reminderPlan {
                guard !Task.isCancelled else { return }
                session.pangguaiNotifications.receive(plan)
            }
        }
        .task {
            for await plan in session.academicViewModel.reminderPlan {
                guard !Task.isCancelled else { return }
                academicReminderReady = plan.ready
                session.academicNotifications.receive(plan)
                syncAcademicWidgetSnapshot(snapshot: latestWidgetSnapshot, ready: plan.ready)
            }
        }
        .task {
            for await snapshot in session.academicViewModel.widgetSnapshot {
                guard !Task.isCancelled else { return }
                latestWidgetSnapshot = snapshot
                syncAcademicWidgetSnapshot(snapshot: snapshot, ready: academicReminderReady)
            }
        }
        .task {
            for await academicState in session.academicViewModel.state {
                guard !Task.isCancelled else { return }
                if case .content(let content) = onEnum(of: academicState) {
                    let termLabel = content.termLabel.isEmpty ? "当前学期" : content.termLabel
                    latestTodaySummary = content.todaySummary
                    latestAcademicTermLabel = termLabel
                    session.liveActivities.autoSyncTodayCourse(
                        summary: content.todaySummary,
                        semesterLabel: termLabel,
                        autoSyncEnabled: autoSyncCourseLiveActivity
                    )
                }
            }
        }
        .onChange(of: autoSyncCourseLiveActivity) { _, enabled in
            if enabled {
                session.liveActivities.autoSyncTodayCourse(
                    summary: latestTodaySummary,
                    semesterLabel: latestAcademicTermLabel,
                    autoSyncEnabled: true
                )
            }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                session.pangguaiNotifications.retry()
                session.academicNotifications.retry()
                session.academicViewModel.onEvent(event: AcademicUiEventRefreshTimeOutputs.shared)
                session.liveActivities.refreshTrackedIdsFromSystem()
                if autoSyncCourseLiveActivity {
                    session.liveActivities.autoSyncTodayCourse(
                        summary: latestTodaySummary,
                        semesterLabel: latestAcademicTermLabel,
                        autoSyncEnabled: true
                    )
                }
            }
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
        #if DEBUG
        .sheet(isPresented: $showDiagnosticsSheet, onDismiss: {
            session.busViewModel.onEvent(event: BusUiEventClearCatalogFeedback.shared)
        }) {
            DiagnosticsSheetView(
                entryEnabled: $diagnosticsEntryEnabled,
                onOpenAuthSheet: {
                    showDiagnosticsSheet = false
                    showAuthSheet = true
                }
            )
            .environment(session)
        }
        #else
        .sheet(isPresented: $showDiagnosticsSheet) {
            DiagnosticsSheetView(entryEnabled: $diagnosticsEntryEnabled)
                .environment(session)
        }
        #endif
    }

    @ToolbarContentBuilder
    private var authToolbarItem: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button("校内账号", systemImage: "person") {
                guard !showDiagnosticsSheet else { return }
                showAuthSheet = true
            }
            .simultaneousGesture(
                LongPressGesture(minimumDuration: 2.0).onEnded { _ in
                    if !diagnosticsEntryEnabled {
                        diagnosticsEntryEnabled = true
                        showDiagnosticsSheet = true
                    }
                }
            )
        }
    }

    @ToolbarContentBuilder
    private var diagnosticsToolbarItem: some ToolbarContent {
        if diagnosticsEntryEnabled {
            ToolbarItem(placement: .topBarTrailing) {
                Button(DiagnosticsSheetView.title, systemImage: DiagnosticsSheetView.symbol) {
                    showDiagnosticsSheet = true
                }
            }
        }
    }

    private func syncAcademicWidgetSnapshot(snapshot: TimetableWidgetSnapshot?, ready: Bool) {
        if let snapshot {
            let rawJson = TimetableWidgetSnapshotCodec.shared.encode(snapshot: snapshot)
            if TimetableWidgetBridge.saveSnapshotJson(rawJson) {
                WidgetCenter.shared.reloadTimelines(ofKind: TimetableWidgetBridge.todayWidgetKind)
                WidgetCenter.shared.reloadTimelines(ofKind: TimetableWidgetBridge.weekWidgetKind)
            }
        } else if ready {
            if TimetableWidgetBridge.clearSnapshot() {
                WidgetCenter.shared.reloadTimelines(ofKind: TimetableWidgetBridge.todayWidgetKind)
                WidgetCenter.shared.reloadTimelines(ofKind: TimetableWidgetBridge.weekWidgetKind)
            }
        }
    }
}

private struct DiagnosticsSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session
    @Binding var entryEnabled: Bool
    @State private var logEntries: [DiagnosticLogEntry] = []
    @State private var clipboardFeedback: String?

    #if DEBUG
    static let title: LocalizedStringKey = "开发者模式"
    static let symbol = "slider.horizontal.3"
    let onOpenAuthSheet: () -> Void
    @State private var activeTab: DeveloperTab = .logs
    @State private var isCustomBus = false
    @State private var busDiagnostics: BusDiagnostics?
    @State private var catalogFeedback: String?
    @State private var busJsonInput = ""
    @State private var maintenanceStates: [ModuleId: Bool] = [:]
    #else
    static let title: LocalizedStringKey = "运行诊断"
    static let symbol = "stethoscope"
    #endif

    var body: some View {
        NavigationStack {
            VStack(spacing: UjsSpacing.sm) {
                #if DEBUG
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
                #else
                logsForm
                #endif
            }
            .navigationTitle(Self.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        dismiss()
                    }
                }
            }
        }
        .onChange(of: entryEnabled) { _, enabled in
            if !enabled { dismiss() }
        }
        .task {
            for await entries in session.container.diagnosticLogStore.entries {
                logEntries = entries
            }
        }
        #if DEBUG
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
        #endif
    }

    private var logsForm: some View {
        Form {
            #if DEBUG
            Section("快捷联调触发") {
                presetRow(items: [
                    ("刷新教务", { session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared) }),
                    ("校验校内会话", { session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared) }),
                    ("刷新门户", { session.portalViewModel.onEvent(event: PortalUiEventRefresh.shared) }),
                    ("刷新公交", { session.busViewModel.onEvent(event: BusUiEventRefresh.shared) }),
                ])
            }
            #else
            Section {
                Toggle("显示诊断入口", isOn: $entryEnabled)
            } footer: {
                Text("关闭后，长按「课表」或「门户」页左上角的账号图标 2 秒，可重新打开诊断入口。")
            }
            #endif

            Section("校园会话诊断") {
                CampusSessionDiagnosticsView()
                #if !DEBUG
                Button("校验校内会话") {
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
                }
                .frame(minHeight: UjsTouchTarget.minimum)
                #endif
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
                Text("仅复制脱敏运行日志，不包含上方的校园会话诊断。")
            }

            Section("脱敏运行日志") {
                if logEntries.isEmpty {
                    Text("暂无运行日志。校验校内会话或使用校园服务后，脱敏日志会显示在这里。")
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

    #if DEBUG
    private var busCatalogForm: some View {
        Form {
            Section {
                LabeledContent("当前数据源", value: isCustomBus ? "自定义标注线路" : "内置默认校内目录")
                Text("在桌面浏览器打开 tools/bus-route-editor/index.html 拖动标注各站点与沿路折线，复制 JSON 后粘贴到下方导入。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            busDiagnosticsSection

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
        .task {
            for await snapshot in session.busViewModel.diagnostics {
                guard !Task.isCancelled else { return }
                busDiagnostics = snapshot
            }
        }
    }

    private var busDiagnosticsSection: some View {
        Section {
            if let lines = busDiagnostics?.lines, !lines.isEmpty {
                ForEach(lines, id: \.lineId) { line in
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text(line.lineNumber)
                            .font(.headline)
                        Text("\(line.requestTime) · \(line.requestStatus)")
                            .foregroundStyle(.secondary)
                        Text("车辆 \(line.vehicleCount) · 有 GPS \(line.gpsCount) · 缺 GPS \(line.missingCount) · 无效 \(line.invalidCount)")
                        Text("实时 \(line.liveCount) · 延迟 \(line.delayedCount) · 可能过期 \(line.staleCount) · 已过期 \(line.expiredCount)")
                        Text("额外历史位置（缓存）\(line.cachedCount) 辆")
                            .foregroundStyle(.secondary)
                    }
                    .font(.subheadline)
                    .monospacedDigit()
                    .fixedSize(horizontal: false, vertical: true)
                }
            } else {
                Label("暂无快照，请先打开公交页，等待车辆定位请求完成。", systemImage: "bus")
                    .foregroundStyle(.secondary)
            }
        } header: {
            Text("公交页最近一次请求快照")
        } footer: {
            Text("这里只显示公交页已获取的数据，不会发起轮询。缓存位置不计入本次请求的车辆数。")
        }
    }

    private var presetsForm: some View {
        Form {
            Section {
                Toggle("显示开发者模式入口", isOn: $entryEnabled)
            } footer: {
                Text("关闭后，长按「课表」或「门户」页左上角的账号图标 2 秒，可重新打开开发者模式。")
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

            Section("胖乖生活 (Pangguai)") {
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
                maintenanceToggle(moduleId: .pangguai, label: "胖乖生活维护态")
                maintenanceToggle(moduleId: .bus, label: "实时公交维护态")
            }
        }
    }
    #endif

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

    #if DEBUG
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
    #endif
}

private struct CampusSessionDiagnosticsView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.scenePhase) private var scenePhase
    @State private var uiState: CampusSessionDiagnosticsUiState = CampusSessionDiagnosticsUiStateLoading.shared

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            switch onEnum(of: uiState) {
            case .loading:
                Text("正在读取本地诊断记录…")
                    .foregroundStyle(.secondary)
            case .empty:
                Label("暂无校园会话记录", systemImage: "person.crop.circle")
                    .foregroundStyle(.secondary)
            case .error:
                Text("无法读取本地诊断记录，请稍后重新打开面板。")
                    .foregroundStyle(UjsSemanticColors.dangerTint)
            case .content(let content):
                LabeledContent("会话状态", value: content.statusText)
                LabeledContent("最近统一认证成功", value: Self.formatTimestamp(content.lastVerifiedAtMillis))
                LabeledContent("上次服务端更新认证 Cookie", value: Self.formatTimestamp(content.lastCookieUpdateAtMillis))
                LabeledContent("本地凭据剩余时间", value: content.localLifetimeText)
                LabeledContent("最近失败", value: content.lastFailureText.isEmpty ? "无记录" : content.lastFailureText)
                if !content.lastFailureText.isEmpty || content.lastFailureAtMillis != 0 {
                    LabeledContent("失败时间", value: Self.formatTimestamp(content.lastFailureAtMillis))
                }
                Text("Cookie 更新时间不含本地导入。本地凭据剩余时间不代表服务端有效期。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .font(.footnote)
        .monospacedDigit()
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            for await next in session.campusAuthViewModel.sessionDiagnostics {
                guard !Task.isCancelled else { return }
                uiState = next
            }
        }
    }

    private static func formatTimestamp(_ epochMillis: Int64) -> String {
        guard epochMillis != 0 else { return "无记录" }
        let date = Date(timeIntervalSince1970: Double(epochMillis) / 1000.0)
        return date.formatted(date: .numeric, time: .standard)
    }
}
