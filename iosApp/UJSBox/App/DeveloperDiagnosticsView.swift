#if DEBUG
import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

private enum DeveloperDiagnosticsTab: String, CaseIterable, Identifiable {
    case logs = "运行日志"
    case busCatalog = "公交调试"
    case presets = "状态与熔断"

    var id: String { rawValue }
}

struct DeveloperDiagnosticsView: View {
    @Environment(UjsSession.self) private var session
    @Binding var entryEnabled: Bool
    let onOpenAuthSheet: () -> Void

    @State private var activeTab: DeveloperDiagnosticsTab = .logs
    @State private var sample: DeveloperSample?
    @State private var isCustomBus = false
    @State private var catalogFeedback: String?
    @State private var busJsonInput = ""
    @State private var maintenanceStates: [ModuleId: Bool] = [:]

    var body: some View {
        VStack(spacing: UjsSpacing.sm) {
            Picker("开发者模块", selection: $activeTab) {
                ForEach(DeveloperDiagnosticsTab.allCases) { tab in
                    Text(tab.rawValue).tag(tab)
                }
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.top, UjsSpacing.sm)

            switch activeTab {
            case .logs:
                DiagnosticsLogsFormView()
            case .busCatalog:
                DeveloperBusCatalogFormView(
                    isCustomBus: isCustomBus,
                    catalogFeedback: catalogFeedback,
                    busJsonInput: $busJsonInput
                )
            case .presets:
                DeveloperPresetsFormView(
                    entryEnabled: $entryEnabled,
                    sample: $sample,
                    maintenanceStates: $maintenanceStates,
                    onOpenAuthSheet: onOpenAuthSheet
                )
            }
        }
        .fullScreenCover(item: $sample) { selection in
            DeveloperSampleView(sample: selection)
        }
        .task {
            for await busState in session.busViewModel.state {
                guard !Task.isCancelled else { return }
                if case .content(let content) = onEnum(of: busState) {
                    isCustomBus = content.isCustomCatalog
                }
            }
        }
        .task {
            for await msg in session.busViewModel.catalogFeedback {
                guard !Task.isCancelled else { return }
                catalogFeedback = msg
            }
        }
        .task {
            for await snap in session.container.remoteConfigStore.snapshot {
                guard !Task.isCancelled else { return }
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
}

struct DeveloperPresetRow: View {
    let items: [(String, () -> Void)]

    var body: some View {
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
}

private struct DeveloperBusCatalogFormView: View {
    @Environment(UjsSession.self) private var session
    let isCustomBus: Bool
    let catalogFeedback: String?
    @Binding var busJsonInput: String

    @State private var busDiagnostics: BusDiagnostics?
    @State private var clipboardFeedback: String?

    var body: some View {
        Form {
            Section {
                LabeledContent("当前数据源", value: isCustomBus ? "自定义标注线路" : "内置默认校内目录")
                Text("在桌面浏览器打开 tools/bus-route-editor/index.html 拖动标注各站点与沿路折线，复制 JSON 后粘贴到下方导入。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            busDiagnosticsSection

            Section("导入桌面网页标注 JSON") {
                DeveloperPresetRow(items: [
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
}

private struct DeveloperPresetsFormView: View {
    @Environment(UjsSession.self) private var session
    @Binding var entryEnabled: Bool
    @Binding var sample: DeveloperSample?
    @Binding var maintenanceStates: [ModuleId: Bool]
    let onOpenAuthSheet: () -> Void
    @State private var feedbackRelayInput = ""
    @State private var feedbackRelayEffective: String?

    var body: some View {
        Form {
            Section {
                Button {
                    sample = .volunteer(VolunteerPreview())
                } label: {
                    Label("志愿服务时长", systemImage: "heart.text.square")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                Button {
                    sample = .mail(MailPreview())
                } label: {
                    Label("校园邮箱", systemImage: "envelope")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
            } header: {
                Text("独立示例")
            } footer: {
                Text("可切换状态并试用操作，不影响真实账号。关闭后丢弃示例更改。")
            }

            Section {
                Toggle("显示开发者模式入口", isOn: $entryEnabled)
            } footer: {
                Text("关闭后，长按「课表」或「服务」页左上角的账号图标 2 秒，可重新打开开发者模式。")
            }

            Section("校内认证 (CampusAuth)") {
                DeveloperPresetRow(items: [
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
                DeveloperPresetRow(items: [
                    ("Loading", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .loading)) }),
                    ("Empty", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .empty)) }),
                    ("Error", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .error)) }),
                    ("VPN冲突", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .vpnConflict)) }),
                    ("Content", { session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .content)) }),
                ])
            }

            Section("门户 (Portal)") {
                DeveloperPresetRow(items: [
                    ("Loading", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .loading)) }),
                    ("Empty", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .empty)) }),
                    ("Error", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .error)) }),
                    ("VPN冲突", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .vpnConflict)) }),
                    ("Content", { session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .content)) }),
                ])
            }

            Section("趣智控水 (Quzhi)") {
                DeveloperPresetRow(items: [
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
                DeveloperPresetRow(items: [
                    ("Loading", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .loading)) }),
                    ("Empty", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .empty)) }),
                    ("Error", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .error)) }),
                    ("Content", { session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .content)) }),
                ])
            }

            Section("实时公交 (Bus)") {
                DeveloperPresetRow(items: [
                    ("Loading", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .loading)) }),
                    ("Empty", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .empty)) }),
                    ("Error", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .error)) }),
                    ("Content", { session.busViewModel.onEvent(event: BusUiEventDebugSetState(preset: .content)) }),
                ])
            }

            Section("意见反馈中继调试") {
                LabeledContent("当前生效", value: feedbackRelayEffective ?? "未配置")
                TextField("http://127.0.0.1:8787 或 https://...", text: $feedbackRelayInput)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .frame(minHeight: UjsTouchTarget.minimum)
                HStack(spacing: UjsSpacing.sm) {
                    Button("应用地址") {
                        let trimmed = feedbackRelayInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        session.feedbackViewModel.setDebugRelayBaseUrl(url: trimmed.isEmpty ? nil : trimmed)
                    }
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    .buttonStyle(.borderedProminent)

                    Button("清除覆盖") {
                        feedbackRelayInput = ""
                        session.feedbackViewModel.setDebugRelayBaseUrl(url: nil)
                    }
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    .buttonStyle(.bordered)
                }
            }
            .task {
                for await settings in session.feedbackViewModel.relaySettings {
                    guard !Task.isCancelled else { return }
                    feedbackRelayEffective = settings.effectiveBaseUrl
                    if feedbackRelayInput.isEmpty, let override = settings.debugOverrideUrl {
                        feedbackRelayInput = override
                    }
                }
            }

            Section("远程熔断 Maintenance 切换") {
                maintenanceToggle(moduleId: .quzhi, label: "趣智饮水维护态")
                maintenanceToggle(moduleId: .pangguai, label: "胖乖生活维护态")
                maintenanceToggle(moduleId: .bus, label: "实时公交维护态")
                maintenanceToggle(moduleId: .feedback, label: "意见反馈维护态")
            }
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
#endif
