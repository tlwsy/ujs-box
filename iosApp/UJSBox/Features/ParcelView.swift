import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct ParcelView: View {
    @Environment(\.scenePhase) private var scenePhase
    let model: ParcelViewModel

    @State private var uiState: ParcelUiState = ParcelUiStateLoading.shared
    @State private var showSmsImportSheet = false
    @State private var editorItem: ParcelEditorItem?
    @State private var showLogoutConfirm = false
    @State private var showClearPickedUpConfirm = false
    @State private var fallbackUrlItem: ParcelFallbackUrlItem?
    @State private var identityRefreshToken = 0
    @State private var autoRefreshCountdown = 60
    @State private var isScreenVisible = false
    @State private var officialExpanded = false
    @State private var officialRefreshToken = 0
    @State private var officialOverrideUrl: String?
    @State private var savedBrightness: CGFloat?

    private var identityForegroundActive: Bool {
        guard isScreenVisible, scenePhase == .active, case .content(let content) = onEnum(of: uiState) else {
            return false
        }
        return content.activeTab == .identityCode && !content.isLoggingOutOfficialSession
    }

    private var autoRefreshKey: String {
        guard identityForegroundActive, case .content(let content) = onEnum(of: uiState),
              content.identityWebPhase == .ready else {
            return "inactive"
        }
        return "active-\(content.identitySource.name)-\(identityRefreshToken)"
    }

    var body: some View {
        Group {
            switch onEnum(of: uiState) {
            case .loading:
                UjsLoadingSkeletonView()
            case .error(let value):
                UjsErrorStateView(error: value.error) {
                    model.onEvent(event: ParcelUiEventRefresh.shared)
                }
            case .maintenance(let value):
                maintenanceView(value.notice)
            case .content(let content):
                contentView(content)
            }
        }
        .navigationTitle("驿站取件")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            for await next in model.state {
                guard !Task.isCancelled else { return }
                uiState = next
                handleLogoutIfNeeded(next)
                syncScreenBrightness()
            }
        }
        .onAppear {
            isScreenVisible = true
            model.onEvent(event: ParcelUiEventSetIdentityForegroundActive(active: identityForegroundActive))
        }
        .onChange(of: identityForegroundActive) { _, active in
            model.onEvent(event: ParcelUiEventSetIdentityForegroundActive(active: active))
            syncScreenBrightness()
        }
        .task(id: autoRefreshKey) {
            autoRefreshCountdown = 60
            guard autoRefreshKey != "inactive" else { return }
            while autoRefreshCountdown > 0 && !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard !Task.isCancelled else { return }
                autoRefreshCountdown -= 1
            }
            if !Task.isCancelled && identityForegroundActive {
                identityRefreshToken += 1
            }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                model.onEvent(event: ParcelUiEventRefresh.shared)
            } else {
                model.onEvent(event: ParcelUiEventSetIdentityForegroundActive(active: false))
            }
            syncScreenBrightness()
        }
        .onDisappear {
            isScreenVisible = false
            restoreScreenBrightness()
            model.onEvent(event: ParcelUiEventSetIdentityForegroundActive(active: false))
        }
        .sheet(isPresented: $showSmsImportSheet) {
            ParcelSmsImportSheet(
                previewParser: { model.previewSmsImport(rawText: $0) },
                onConfirmImport: { raw in
                    model.onEvent(event: ParcelUiEventImportFromText(rawText: raw))
                }
            )
        }
        .sheet(item: $editorItem) { item in
            ParcelManualEditorSheet(editing: item.record) { code, station, courier, shelf, note in
                if let existing = item.record {
                    model.onEvent(event: ParcelUiEventUpdateParcel(
                        id: existing.id,
                        pickupCode: code,
                        stationName: station,
                        courier: courier,
                        shelfOrLocker: shelf,
                        note: note
                    ))
                } else {
                    model.onEvent(event: ParcelUiEventAddManualParcel(
                        pickupCode: code,
                        stationName: station,
                        courier: courier,
                        shelfOrLocker: shelf,
                        note: note
                    ))
                }
            }
        }
        .fullScreenCover(item: $fallbackUrlItem) { item in
            ParcelIsolatedFallbackSheet(url: item.url, title: "官方取件页面")
        }
        .confirmationDialog("退出淘宝官方登录？", isPresented: $showLogoutConfirm, titleVisibility: .visible) {
            Button("确认退出", role: .destructive) {
                model.onEvent(event: ParcelUiEventRequestLogoutOfficialSession.shared)
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("将清除驿站取件专属网页会话与缓存，不会删除本机取件码，也不会影响校内服务。")
        }
        .confirmationDialog("清空已取记录？", isPresented: $showClearPickedUpConfirm, titleVisibility: .visible) {
            Button("清空已取", role: .destructive) {
                model.onEvent(event: ParcelUiEventClearPickedUp.shared)
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("仅删除“已取历史”中的记录，待取包裹不会被影响。")
        }
    }

    @ViewBuilder
    private func maintenanceView(_ notice: MaintenanceNotice) -> some View {
        let fallbackUrl = notice.originalServiceUrl
            .flatMap { ParcelWebPolicy.shared.isAllowedNavigationUrl(raw: $0) ? $0 : nil }
            ?? ParcelWebPolicy.shared.TAOBAO_IDENTITY_URL
        ContentUnavailableView {
            Label(notice.title.isEmpty ? "驿站取件维护中" : notice.title, systemImage: "wrench.and.screwdriver")
        } description: {
            Text(notice.message.isEmpty ? "请稍后重试，或点击下方在隔离网页中打开官方取件页面。" : notice.message)
        } actions: {
            Button {
                fallbackUrlItem = ParcelFallbackUrlItem(url: fallbackUrl)
            } label: {
                Label("在隔离网页中打开官方页面", systemImage: "safari")
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            .ujsGlassButton(prominent: true)
        }
        .padding(UjsSpacing.lg)
    }

    @ViewBuilder
    private func contentView(_ state: ParcelUiStateContent) -> some View {
        VStack(spacing: UjsSpacing.sm) {
            Picker(
                "取件视图",
                selection: Binding(
                    get: { state.activeTab },
                    set: { model.onEvent(event: ParcelUiEventSelectTab(tab: $0)) }
                )
            ) {
                Text("身份码").tag(ParcelTab.identityCode)
                Text(state.pendingCount > 0 ? "取件码 (\(state.pendingCount))" : "取件码")
                    .monospacedDigit()
                    .tag(ParcelTab.pickupCodes)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.top, UjsSpacing.sm)

            if let bannerMessage = state.inlineError ?? state.inlineNotice {
                let isError = state.inlineError != nil
                HStack(spacing: UjsSpacing.sm) {
                    Text(bannerMessage)
                        .font(.footnote)
                        .foregroundStyle(isError ? UjsSemanticColors.dangerTint : .primary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button {
                        model.onEvent(event: ParcelUiEventDismissNotice.shared)
                    } label: {
                        Image(systemName: "xmark")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("关闭提示")
                }
                .padding(.leading, UjsSpacing.md)
                .padding(.trailing, UjsSpacing.xs)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                )
                .padding(.horizontal, UjsSpacing.lg)
            }

            switch state.activeTab {
            case .identityCode:
                identityTab(state)
            case .pickupCodes:
                pickupCodesTab(state)
            }
        }
        .background(UjsSemanticColors.surfaceGrouped)
    }

    @ViewBuilder
    private func identityTab(_ state: ParcelUiStateContent) -> some View {
        VStack(spacing: UjsSpacing.sm) {
            HStack(spacing: UjsSpacing.sm) {
                UjsGlassContainer(spacing: UjsSpacing.sm) {
                    HStack(spacing: UjsSpacing.sm) {
                        sourceButton(
                            title: "淘宝身份码",
                            selected: state.identitySource == .taobao
                        ) {
                            model.onEvent(event: ParcelUiEventSelectIdentitySource(source: .taobao))
                        }
                        sourceButton(
                            title: "菜鸟身份码",
                            selected: state.identitySource == .cainiao
                        ) {
                            model.onEvent(event: ParcelUiEventSelectIdentitySource(source: .cainiao))
                        }
                    }
                }
                Spacer(minLength: 0)
                Button {
                    identityRefreshToken += 1
                } label: {
                    Image(systemName: "arrow.clockwise")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .disabled(state.isLoggingOutOfficialSession)
                .accessibilityLabel("刷新身份码")

                if state.hasOfficialSessionHint || state.identityWebPhase == .ready {
                    Button {
                        showLogoutConfirm = true
                    } label: {
                        Image(systemName: "rectangle.portrait.and.arrow.right")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(state.isLoggingOutOfficialSession)
                    .accessibilityLabel("退出淘宝官方登录")
                }
            }
            .padding(.horizontal, UjsSpacing.lg)

            Text(identityStatusBanner(state))
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(identityBannerColor(state.identityWebPhase))
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, UjsSpacing.md)
                .padding(.vertical, UjsSpacing.sm)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                )
                .padding(.horizontal, UjsSpacing.lg)

            ZStack {
                if state.isLoggingOutOfficialSession {
                    UjsLoadingSkeletonView(count: 2)
                } else {
                    ParcelIsolatedWebView(
                        mode: .identity,
                        identitySource: state.identitySource,
                        refreshToken: identityRefreshToken,
                        active: state.activeTab == .identityCode && scenePhase == .active,
                        onReportPhase: { phase, message in
                            model.onEvent(event: ParcelUiEventReportIdentityWebPhase(phase: phase, message: message))
                        },
                        onReportScanVisibility: { visible in
                            model.onEvent(event: ParcelUiEventReportScanCodeVisibility(visible: visible))
                        }
                    )
                }

                // Prevent dynamic identity codes from leaking in app-switcher snapshots or lock screen.
                if scenePhase != .active {
                    VStack(spacing: UjsSpacing.sm) {
                        Image(systemName: "lock.shield")
                            .font(.largeTitle)
                            .foregroundStyle(.secondary)
                        Text("已隐藏动态身份码")
                            .font(.headline)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(.ultraThinMaterial)
                }
            }
            .privacySensitive()
            .clipShape(RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.bottom, UjsSpacing.md)
        }
    }

    @ViewBuilder
    private func sourceButton(title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.subheadline.weight(.medium))
                .padding(.horizontal, UjsSpacing.md)
                .frame(minHeight: UjsTouchTarget.minimum)
        }
        .ujsGlassButton(prominent: selected)
    }

    @ViewBuilder
    private func pickupCodesTab(_ state: ParcelUiStateContent) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                HStack(spacing: UjsSpacing.sm) {
                    Button {
                        showSmsImportSheet = true
                    } label: {
                        Label("粘贴短信", systemImage: "doc.on.clipboard")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: true)

                    Button {
                        editorItem = ParcelEditorItem(record: nil)
                    } label: {
                        Label("手动添加", systemImage: "plus")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: false)
                }

                officialParcelsCard(state)

                if state.stationGroups.isEmpty {
                    UjsEmptyStateView(
                        systemImage: "shippingbox",
                        title: "暂无本机待取件",
                        description: "粘贴快递短信即可自动提取取件码与驿站位置，离线或账号受限时也能随时查看。",
                        actionTitle: "粘贴短信导入"
                    ) {
                        showSmsImportSheet = true
                    }
                } else {
                    ForEach(state.stationGroups, id: \.stationName) { group in
                        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                            HStack {
                                Text(group.stationName.isEmpty ? "未分类驿站" : group.stationName)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.tint)
                                Spacer()
                                Text("\(group.parcels.count) 件")
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            ForEach(group.parcels, id: \.id) { record in
                                parcelRecordCard(record, isPickedUp: false)
                            }
                        }
                    }
                }

                if !state.pickedUpParcels.isEmpty {
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        HStack {
                            Button {
                                model.onEvent(event: ParcelUiEventToggleShowPickedUp.shared)
                            } label: {
                                Label(
                                    "已取历史 (\(state.pickedUpParcels.count))",
                                    systemImage: state.showPickedUp ? "chevron.up" : "chevron.down"
                                )
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                                .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.plain)
                            Spacer()
                            if state.showPickedUp {
                                Button("清空已取", role: .destructive) {
                                    showClearPickedUpConfirm = true
                                }
                                .frame(minHeight: UjsTouchTarget.minimum)
                            }
                        }

                        if state.showPickedUp {
                            ForEach(state.pickedUpParcels, id: \.id) { record in
                                parcelRecordCard(record, isPickedUp: true)
                            }
                        }
                    }
                }
            }
            .padding(UjsSpacing.lg)
        }
    }

    @ViewBuilder
    private func officialParcelsCard(_ state: ParcelUiStateContent) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(spacing: UjsSpacing.sm) {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text("官方待取包裹")
                        .font(.headline)
                    Text(officialParcelsSubtitle(state.officialParcelsPhase, message: state.officialParcelsMessage))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                if officialExpanded {
                    Button {
                        officialRefreshToken += 1
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel("刷新官方包裹")
                }
                Button {
                    officialExpanded.toggle()
                } label: {
                    Text(officialExpanded ? "收起" : "展开查看")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
            }

            if officialExpanded && !state.isLoggingOutOfficialSession {
                HStack(spacing: UjsSpacing.sm) {
                    sourceButton(title: "全部待取（含京东入站）", selected: officialOverrideUrl == nil) {
                        officialOverrideUrl = nil
                    }
                    sourceButton(
                        title: "运单号查包裹",
                        selected: officialOverrideUrl == ParcelWebPolicy.shared.TAOBAO_ADD_PACKAGE_URL
                    ) {
                        officialOverrideUrl = ParcelWebPolicy.shared.TAOBAO_ADD_PACKAGE_URL
                    }
                }

                ParcelIsolatedWebView(
                    mode: .officialParcels,
                    identitySource: state.identitySource,
                    overrideUrl: officialOverrideUrl,
                    refreshToken: officialRefreshToken,
                    active: officialExpanded && state.activeTab == .pickupCodes && scenePhase == .active,
                    onReportPhase: { phase, message in
                        model.onEvent(event: ParcelUiEventReportOfficialParcelsPhase(phase: phase, message: message))
                    }
                )
                .frame(height: UjsSpacing.xxxl * 12)
                .clipShape(RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
            }
        }
        .padding(UjsSpacing.lg)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    @ViewBuilder
    private func parcelRecordCard(_ record: ParcelRecord, isPickedUp: Bool) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(alignment: .firstTextBaseline, spacing: UjsSpacing.sm) {
                Text(record.pickupCode)
                    .font(.title2.bold())
                    .monospacedDigit()
                Spacer(minLength: 0)
                if !isPickedUp && record.overdueLevel != .normal {
                    let isOverdue = record.overdueLevel == .overdue
                    Text(isOverdue ? "滞留预警 · 避免退回" : "已入库超 48 小时")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(isOverdue ? UjsSemanticColors.dangerTint : UjsSemanticColors.warningTint)
                }
            }

            let meta = [record.stationName, record.courier, record.shelfOrLocker]
                .filter { !$0.isEmpty }
                .joined(separator: " · ")
            if !meta.isEmpty {
                Text(meta)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }

            let timeText: String = {
                if isPickedUp, let pickedUpAt = record.pickedUpAtEpochMillis {
                    return "已取于 \(formatParcelTime(pickedUpAt.int64Value))"
                }
                return "登记于 \(formatParcelTime(record.arrivedAtEpochMillis))"
            }()
            Text(record.note.isEmpty ? timeText : "\(timeText) · \(record.note)")
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(.secondary)

            HStack(spacing: UjsSpacing.xs) {
                Button {
                    if isPickedUp {
                        model.onEvent(event: ParcelUiEventRestorePending(id: record.id))
                    } else {
                        model.onEvent(event: ParcelUiEventMarkPickedUp(id: record.id))
                    }
                } label: {
                    Label(
                        isPickedUp ? "恢复待取" : "标记已取",
                        systemImage: isPickedUp ? "arrow.uturn.backward" : "checkmark.circle"
                    )
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)

                Spacer(minLength: 0)

                Button {
                    UIPasteboard.general.string = record.pickupCode
                } label: {
                    Image(systemName: "doc.on.doc")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("复制取件码")

                Button {
                    editorItem = ParcelEditorItem(record: record)
                } label: {
                    Image(systemName: "pencil")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("编辑取件记录")

                Button(role: .destructive) {
                    model.onEvent(event: ParcelUiEventDeleteParcel(id: record.id))
                } label: {
                    Image(systemName: "trash")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("删除取件记录")
            }
        }
        .padding(UjsSpacing.lg)
        .background(
            isPickedUp ? UjsSemanticColors.surfaceSecondary : Color(.systemBackground),
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    private func handleLogoutIfNeeded(_ next: ParcelUiState) {
        guard case .content(let content) = onEnum(of: next),
              content.isLoggingOutOfficialSession,
              content.logoutRequestToken != 0 else { return }
        fallbackUrlItem = nil
        ParcelWebSessionStore.shared.requestLogoutCleanup(for: model, token: content.logoutRequestToken)
    }

    private func syncScreenBrightness() {
        let shouldBoost: Bool
        if scenePhase == .active, case .content(let content) = onEnum(of: uiState) {
            shouldBoost = content.activeTab == .identityCode &&
                content.scanCodeVisible &&
                !content.isLoggingOutOfficialSession
        } else {
            shouldBoost = false
        }

        guard let screen = activeWindowScreen() else { return }
        if shouldBoost {
            if savedBrightness == nil {
                savedBrightness = screen.brightness
            }
            screen.brightness = 1.0
        } else {
            restoreScreenBrightness()
        }
    }

    private func restoreScreenBrightness() {
        guard let previous = savedBrightness, let screen = activeWindowScreen() else { return }
        screen.brightness = previous
        savedBrightness = nil
    }

    private func activeWindowScreen() -> UIScreen? {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first(where: { $0.activationState == .foregroundActive })?
            .screen
            ?? UIApplication.shared.connectedScenes
                .compactMap { $0 as? UIWindowScene }
                .first?
                .screen
    }

    private func identityStatusBanner(_ state: ParcelUiStateContent) -> String {
        if state.isLoggingOutOfficialSession { return "正在清除官方网页会话…" }
        switch state.identityWebPhase {
        case .ready:
            return state.scanCodeVisible
                ? "动态身份码已就绪 · 约 \(autoRefreshCountdown)s 后自动换码 · 已提亮，点击条码横屏放大"
                : "动态身份码已加载 · 约 \(autoRefreshCountdown)s 后自动换码 · 点击条码可横屏放大"
        case .expired:
            return state.identityWebMessage ?? "身份码已过期，请点击刷新获取新码"
        case .loginRequired:
            return state.identityWebMessage ?? "请在下方官方登录页完成淘宝授权（凭据不经由本应用保存）"
        case .challengeRequired:
            return state.identityWebMessage ?? "触发官方安全验证，请在下方完成后自动恢复"
        case .error:
            return state.identityWebMessage ?? "官方页面暂不可用，请重试或切换至取件码"
        case .idle, .loading:
            return "正在连接官方身份码页面…"
        }
    }

    private func identityBannerColor(_ phase: ParcelWebSessionPhase) -> Color {
        switch phase {
        case .expired, .challengeRequired: UjsSemanticColors.warningTint
        case .error: UjsSemanticColors.dangerTint
        case .ready: .accentColor
        case .idle, .loading: .secondary
        case .loginRequired: .primary
        }
    }

    private func officialParcelsSubtitle(_ phase: ParcelWebSessionPhase, message: String?) -> String {
        switch phase {
        case .ready: "已同步官方菜鸟/淘宝待取列表（含京东入站包裹）"
        case .loginRequired: message ?? "展开后登录淘宝即可同步官方待取列表"
        case .challengeRequired: message ?? "需要完成官方安全验证"
        case .error: message ?? "官方列表暂不可用，可先使用下方本机取件码"
        case .loading: "正在加载官方包裹列表…"
        case .idle, .expired: "内嵌淘宝官方待取包裹，含京东等已入菜鸟驿站包裹"
        }
    }

    private func formatParcelTime(_ epochMillis: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(epochMillis) / 1000.0)
        return Self.timeFormatter.string(from: date)
    }

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.dateFormat = "M月d日 HH:mm"
        return formatter
    }()
}

private struct ParcelEditorItem: Identifiable {
    let id: String
    let record: ParcelRecord?

    init(record: ParcelRecord?) {
        self.record = record
        self.id = record?.id ?? "new-\(UUID().uuidString)"
    }
}

private struct ParcelFallbackUrlItem: Identifiable {
    let id: String
    let url: String

    init(url: String) {
        self.url = url
        self.id = url
    }
}
