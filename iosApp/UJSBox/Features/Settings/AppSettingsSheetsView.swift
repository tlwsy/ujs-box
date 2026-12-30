import SwiftUI
@preconcurrency import UJSBoxShared

extension AppAppearanceMode {
    var displayLabel: String {
        switch self {
        case .system: return "跟随系统"
        case .light: return "浅色"
        case .dark: return "深色"
        }
    }

    var preferredColorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
}

struct SettingsAppearanceSheetView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.dismiss) private var dismiss
    let currentMode: AppAppearanceMode

    var body: some View {
        NavigationStack {
            List {
                Section("外观模式") {
                    Picker("外观模式", selection: Binding(
                        get: { currentMode },
                        set: { session.appUxPreferencesViewModel.setAppearanceMode(mode: $0) }
                    )) {
                        Text("跟随系统").tag(AppAppearanceMode.system)
                        Text("浅色").tag(AppAppearanceMode.light)
                        Text("深色").tag(AppAppearanceMode.dark)
                    }
                    .pickerStyle(.segmented)
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("外观主题")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

struct SettingsDataAndCacheSheetView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.dismiss) private var dismiss
    let onClearCaches: () -> Void
    let onResetDashboard: () -> Void
    let onReopenOnboarding: () -> Void
    let onOpenWater: () -> Void

    @State private var feedback: String?
    @State private var wipeError: String?
    @State private var showConfirmWipe = false
    @State private var wiping = false
    @State private var blockedWaterMessage: String?

    var body: some View {
        let hasPendingWater = session.accountManagement.hasUnsettledWaterSession()
        NavigationStack {
            List {
                Section {
                    Button {
                        onClearCaches()
                        feedback = "已清理非凭据缓存与诊断日志"
                    } label: {
                        Label("清理非凭据缓存", systemImage: "trash")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(wiping)
                } header: {
                    Text("安全清理")
                } footer: {
                    Text("仅清理公交线路缓存、远程配置缓存与本地诊断日志；不会删除任何账号登录凭据、自定义课表或未结算控水订单。")
                }

                Section("偏好重置") {
                    Button {
                        onResetDashboard()
                        feedback = "今日页快捷栏与卡片已恢复默认"
                    } label: {
                        Label("恢复默认今日页布局", systemImage: "arrow.counterclockwise")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(wiping)

                    Button {
                        onReopenOnboarding()
                        dismiss()
                    } label: {
                        Label("重新显示新手引导", systemImage: "sparkles")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(wiping)
                }

                Section {
                    if hasPendingWater {
                        Text("检测到未结算的趣智用水订单，请先在趣智饮水页完成停水与结算核对后再清除全部数据。")
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }
                    Button(role: .destructive) {
                        wipeError = nil
                        showConfirmWipe = true
                    } label: {
                        Label(
                            wiping ? "正在清除…" : "清除全部本地数据（重置应用）",
                            systemImage: "exclamationmark.triangle"
                        )
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(wiping)
                } header: {
                    Text("危险操作")
                } footer: {
                    Text("将退出所有服务并清除 Keychain 凭据、离线课表/缓存、隔离网页会话、本地提醒、微件、灵动岛以及匿名意见反馈的历史访问权（已公开的 GitHub Issue 不会删除）。")
                }

                if let wipeError {
                    Section {
                        Text(wipeError)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }
                }

                if let feedback {
                    Section {
                        Text(feedback)
                            .font(.footnote)
                            .foregroundStyle(.tint)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .interactiveDismissDisabled(wiping)
            .navigationTitle("数据与缓存")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                        .disabled(wiping)
                }
            }
            .alert("确认清除全部本地数据？", isPresented: $showConfirmWipe) {
                Button("取消", role: .cancel) {}
                Button("确认清除", role: .destructive) {
                    performFullWipe()
                }
            } message: {
                Text("此操作不可撤销：将清空所有校园与第三方登录凭据、本地缓存、自定义课表与网页会话，且无法继续在应用内查看此前提交的匿名反馈回复（已公开 Issue 仍保留）。若存在未结算用水订单，系统将自动阻止清除。")
            }
            .alert(
                "暂不可清除数据",
                isPresented: Binding(
                    get: { blockedWaterMessage != nil },
                    set: { if !$0 { blockedWaterMessage = nil } }
                ),
                presenting: blockedWaterMessage
            ) { _ in
                Button("前往趣智饮水核对") {
                    blockedWaterMessage = nil
                    dismiss()
                    onOpenWater()
                }
                Button("知道了", role: .cancel) {
                    blockedWaterMessage = nil
                }
            } message: { message in
                Text(message)
            }
        }
    }

    private func performFullWipe() {
        guard !wiping else { return }
        guard let runner = session.onRequestFullWipe else {
            wipeError = "当前会话不支持重置，请重启应用后重试。"
            return
        }
        wiping = true
        wipeError = nil
        Task { @MainActor in
            let outcome = await runner()
            switch outcome {
            case .success:
                wiping = false
                dismiss()
            case .blockedByUnsettledWater(let message):
                wiping = false
                blockedWaterMessage = message
            case .failed(let message):
                wiping = false
                wipeError = message
            }
        }
    }
}

struct SettingsAboutSheetView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    let updateState: AppUpdateUiState?
    let onOpenFeedback: () -> Void
    let onOpenGuide: () -> Void

    @State private var presentedRelease: AppReleaseInfo?

    private var shortVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.5.0"
    }

    private var buildVersion: String {
        Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
    }

    private var updateDetail: String {
        guard let state = updateState else { return "检查是否有新版本" }
        switch onEnum(of: state.status) {
        case .idle: return "检查是否有新版本"
        case .checking: return "正在检查更新…"
        case .upToDate: return "已是最新版本"
        case .updateAvailable(let value): return "发现新版本 v\(value.releaseInfo.version)"
        case .failed(let value): return value.message
        }
    }

    var body: some View {
        let about = AppContentCatalog.shared.about
        NavigationStack {
            List {
                Section {
                    HStack(spacing: UjsSpacing.md) {
                        Image("AppBrandIcon")
                            .resizable()
                            .scaledToFit()
                            .frame(width: UjsTouchTarget.waterPrimary, height: UjsTouchTarget.waterPrimary)
                            .clipShape(RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                    .strokeBorder(Color(.separator).opacity(0.35), lineWidth: 0.5)
                            )
                            .accessibilityLabel(about.name)
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text(about.name).font(.headline)
                            Text("版本 \(shortVersion) (\(buildVersion)) · \(about.developer)")
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                            Text(about.subtitle)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, UjsSpacing.xs)
                }

                Section("版本与合规") {
                    Button {
                        handleUpdateTap()
                    } label: {
                        LabeledContent {
                            HStack(spacing: UjsSpacing.xs) {
                                if updateState?.hasUnreadUpdateBadge == true {
                                    Circle()
                                        .fill(UjsSemanticColors.successTint)
                                        .frame(width: UjsSpacing.sm, height: UjsSpacing.sm)
                                }
                                Text(updateDetail)
                                    .font(.subheadline)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                        } label: {
                            Label("检查更新", systemImage: "arrow.triangle.2.circlepath")
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.plain)

                    NavigationLink {
                        SettingsLegalDocumentView(document: AppContentCatalog.shared.privacyPolicy)
                    } label: {
                        Label(AppContentCatalog.shared.privacyPolicy.title, systemImage: "hand.raised")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    NavigationLink {
                        SettingsLegalDocumentView(document: AppContentCatalog.shared.termsOfService)
                    } label: {
                        Label(AppContentCatalog.shared.termsOfService.title, systemImage: "doc.plaintext")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }

                    NavigationLink {
                        SettingsOpenSourceLicensesView()
                    } label: {
                        Label(AppContentCatalog.shared.openSourceLicenses.title, systemImage: "curlybraces")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }

                Section("鸣谢") {
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        ForEach(Array(about.acknowledgements.enumerated()), id: \.offset) { _, line in
                            Text(line)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, UjsSpacing.xs)
                }

                Section("仓库与反馈") {
                    if let repoURL = settingsHttpsURL(about.repositoryUrl) {
                        Button {
                            openURL(repoURL)
                        } label: {
                            Label("查看开源仓库（GitHub）", systemImage: "arrow.up.right.square")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                    Button {
                        dismiss()
                        onOpenFeedback()
                    } label: {
                        Label("应用内意见反馈", systemImage: "square.and.pencil")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    if let issuesURL = settingsHttpsURL(about.issuesUrl) {
                        Button {
                            openURL(issuesURL)
                        } label: {
                            Label("前往 GitHub Issues", systemImage: "exclamationmark.bubble")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                    }
                    Button {
                        dismiss()
                        onOpenGuide()
                    } label: {
                        Label("查看新手引导与账号说明", systemImage: "graduationcap")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("关于 UJS Box")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .sheet(item: Binding(
                get: { presentedRelease.map(SettingsReleaseSheetItem.init) },
                set: { if $0 == nil { presentedRelease = nil } }
            )) { item in
                SettingsAppUpdateSheetView(
                    release: item.release,
                    currentVersion: shortVersion,
                    onIgnore: { version in
                        session.appUpdateViewModel.ignoreVersion(version: version)
                    }
                )
            }
        }
    }

    private func handleUpdateTap() {
        if let state = updateState {
            switch onEnum(of: state.status) {
            case .updateAvailable(let available):
                presentedRelease = available.releaseInfo
                return
            case .checking:
                return
            default:
                break
            }
        }
        let nowMillis = Int64(Date().timeIntervalSince1970 * 1000)
        session.appUpdateViewModel.checkManually(currentVersion: shortVersion, nowEpochMillis: nowMillis)
    }
}

private struct SettingsReleaseSheetItem: Identifiable {
    let release: AppReleaseInfo
    var id: String { release.version }
}
