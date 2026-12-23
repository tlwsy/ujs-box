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
    @State private var authSheetItem: ParcelAuthSheetItem?
    @State private var fallbackUrlItem: ParcelFallbackUrlItem?
    @State private var isScreenVisible = false
    @State private var savedBrightness: CGFloat?

    private var identityForegroundActive: Bool {
        guard isScreenVisible, scenePhase == .active, case .content(let content) = onEnum(of: uiState) else {
            return false
        }
        return content.activeTab == .identityCode && !content.isLoggingOutOfficialSession
    }

    private var silentIdentityToken: Int64 {
        guard case .content(let content) = onEnum(of: uiState), !content.isLoggingOutOfficialSession else { return 0 }
        return content.silentIdentityExtractionToken
    }

    private var silentParcelsToken: Int64 {
        guard case .content(let content) = onEnum(of: uiState), !content.isLoggingOutOfficialSession else { return 0 }
        return content.silentParcelsExtractionToken
    }

    private var silentWaybillToken: Int64 {
        guard case .content(let content) = onEnum(of: uiState), !content.isLoggingOutOfficialSession else { return 0 }
        return content.silentWaybillExtractionToken
    }

    private var silentWaybillQuery: String {
        guard case .content(let content) = onEnum(of: uiState) else { return "" }
        return content.silentWaybillQuery
    }

    private var expandedBarcodePresented: Binding<Bool> {
        Binding(
            get: {
                guard case .content(let content) = onEnum(of: uiState) else { return false }
                return content.nativeIdentity.isExpanded && content.nativeIdentity.isRenderable
            },
            set: { isPresented in
                if case .content(let content) = onEnum(of: uiState),
                   content.nativeIdentity.isExpanded != isPresented {
                    model.onEvent(event: ParcelUiEventToggleNativeCodeExpanded.shared)
                }
            }
        )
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
        .task(id: silentIdentityToken) {
            let token = silentIdentityToken
            guard token != 0 else { return }
            let (payload, failure) = await ParcelSilentWebExtractor.extract(
                startScript: ParcelProjectionScripts.shared.START_SILENT_IDENTITY_EXTRACT_SCRIPT,
                pollScript: ParcelProjectionScripts.shared.POLL_SILENT_IDENTITY_SCRIPT
            )
            guard !Task.isCancelled else { return }
            model.onEvent(event: ParcelUiEventReportSilentIdentityResult(
                token: token,
                rawMtopJson: payload,
                failure: failure
            ))
        }
        .task(id: silentParcelsToken) {
            let token = silentParcelsToken
            guard token != 0 else { return }
            let (payload, failure) = await ParcelSilentWebExtractor.extract(
                startScript: ParcelProjectionScripts.shared.START_SILENT_PARCELS_EXTRACT_SCRIPT,
                pollScript: ParcelProjectionScripts.shared.POLL_SILENT_PARCELS_SCRIPT
            )
            guard !Task.isCancelled else { return }
            model.onEvent(event: ParcelUiEventReportSilentParcelsResult(
                token: token,
                rawMtopJson: payload,
                failure: failure
            ))
        }
        .task(id: silentWaybillToken) {
            let token = silentWaybillToken
            guard token != 0 else { return }
            let query = silentWaybillQuery
            let (payload, failure) = await ParcelSilentWebExtractor.extract(
                startScript: ParcelProjectionScripts.shared.buildSilentWaybillExtractScript(rawWaybillNo: query),
                pollScript: ParcelProjectionScripts.shared.POLL_SILENT_WAYBILL_SCRIPT
            )
            guard !Task.isCancelled else { return }
            model.onEvent(event: ParcelUiEventReportSilentWaybillResult(
                token: token,
                rawMtopJson: payload,
                failure: failure
            ))
        }
        .onAppear {
            isScreenVisible = true
            model.onEvent(event: ParcelUiEventSetIdentityForegroundActive(active: identityForegroundActive))
        }
        .onChange(of: identityForegroundActive) { _, active in
            model.onEvent(event: ParcelUiEventSetIdentityForegroundActive(active: active))
            syncScreenBrightness()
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
        .fullScreenCover(item: $authSheetItem) { item in
            ParcelTaobaoAuthSheet(initialUrl: item.url, title: item.title) { cookies in
                model.onEvent(event: ParcelUiEventSyncOfficialSessionCookies(cookies: cookies))
            }
        }
        .fullScreenCover(item: $fallbackUrlItem) { item in
            ParcelIsolatedFallbackSheet(url: item.url, title: "官方取件页面")
        }
        .fullScreenCover(isPresented: expandedBarcodePresented) {
            if case .content(let content) = onEnum(of: uiState) {
                ParcelFullscreenBarcodeSheet(identity: content.nativeIdentity) {
                    if case .content(let latest) = onEnum(of: uiState), latest.nativeIdentity.isExpanded {
                        model.onEvent(event: ParcelUiEventToggleNativeCodeExpanded.shared)
                    }
                }
            }
        }
        .confirmationDialog("退出淘宝官方登录？", isPresented: $showLogoutConfirm, titleVisibility: .visible) {
            Button("确认退出", role: .destructive) {
                model.onEvent(event: ParcelUiEventRequestLogoutOfficialSession.shared)
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("将清除淘宝授权会话与官方同步包裹，不会删除本机手动或短信录入的取件码，也不会影响校内服务。")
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
                let totalActive = state.pendingCount + state.inTransitCount
                Text(totalActive > 0 ? "取件码 (\(totalActive))" : "取件码")
                    .monospacedDigit()
                    .tag(ParcelTab.pickupCodes)
                Text("身份码").tag(ParcelTab.identityCode)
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
            case .pickupCodes:
                pickupCodesTab(state)
            case .identityCode:
                identityTab(state)
            }
        }
        .background(UjsSemanticColors.surfaceGrouped)
    }

    @ViewBuilder
    private func identityTab(_ state: ParcelUiStateContent) -> some View {
        let isChallenge = state.nativeIdentityPhase == .riskControlFallback
        VStack(spacing: UjsSpacing.sm) {
            HStack(spacing: UjsSpacing.sm) {
                Text("淘宝身份码")
                    .font(.headline)
                Spacer(minLength: 0)
                if state.hasNativeSession {
                    Button {
                        model.onEvent(event: ParcelUiEventRefreshNativeIdentity.shared)
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(state.isLoggingOutOfficialSession)
                    .accessibilityLabel("刷新身份码")
                }

                if state.hasNativeSession || state.hasOfficialSessionHint ||
                    state.nativeIdentityPhase == .ready {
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
                .foregroundStyle(identityBannerColor(state))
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
                    ParcelNativeIdentityCard(
                        phase: state.nativeIdentityPhase,
                        message: state.nativeIdentityMessage,
                        identity: state.nativeIdentity,
                        onRefresh: {
                            model.onEvent(event: ParcelUiEventRefreshNativeIdentity.shared)
                        },
                        onExpandBarcode: {
                            model.onEvent(event: ParcelUiEventToggleNativeCodeExpanded.shared)
                        },
                        onOpenTaobaoAuth: {
                            openTaobaoAuth(isChallenge: isChallenge)
                        }
                    )
                }

                // Prevent dynamic identity codes from leaking in app-switcher snapshots or lock screen.
                if scenePhase != .active && state.nativeIdentity.isRenderable {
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
            .background(Color(.systemBackground))
            .clipShape(RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.bottom, UjsSpacing.md)
        }
    }

    @ViewBuilder
    private func pickupCodesTab(_ state: ParcelUiStateContent) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                ParcelInlineWaybillSearchCard(
                    searchState: state.waybillSearch,
                    hasNativeSession: state.hasNativeSession,
                    isLoggingOut: state.isLoggingOutOfficialSession,
                    onEvent: { model.onEvent(event: $0) },
                    onOpenTaobaoAuth: { openTaobaoAuth(isChallenge: $0) }
                )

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

                officialSyncBar(state)

                if state.stationGroups.isEmpty && state.inTransitParcels.isEmpty {
                    UjsEmptyStateView(
                        systemImage: "shippingbox",
                        title: "暂无待取件",
                        description: "输入运单号自动查取件码或在途物流；登录淘宝后可同步官方待取包裹，也可粘贴短信导入。",
                        actionTitle: state.hasNativeSession ? "同步官方包裹" : "粘贴短信导入"
                    ) {
                        if state.hasNativeSession {
                            model.onEvent(event: ParcelUiEventSyncOfficialParcels.shared)
                        } else {
                            showSmsImportSheet = true
                        }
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

                    if !state.inTransitParcels.isEmpty {
                        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                            HStack {
                                Text("在途快递")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text("\(state.inTransitParcels.count) 件")
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            ForEach(state.inTransitParcels, id: \.id) { record in
                                ParcelInTransitCardView(
                                    record: record,
                                    onRefresh: {
                                        model.onEvent(event: ParcelUiEventSearchWaybill(waybillNo: record.waybillNo))
                                    },
                                    onDelete: {
                                        model.onEvent(event: ParcelUiEventDeleteParcel(id: record.id))
                                    }
                                )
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
    private func officialSyncBar(_ state: ParcelUiStateContent) -> some View {
        HStack(spacing: UjsSpacing.sm) {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text("官方包裹自动提取")
                    .font(.headline)
                Text(officialParcelsSubtitle(state))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            if state.hasNativeSession {
                Button {
                    model.onEvent(event: ParcelUiEventSyncOfficialParcels.shared)
                } label: {
                    Label(state.officialSyncPhase == .syncing ? "同步中…" : "同步", systemImage: "arrow.clockwise")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
                .disabled(state.officialSyncPhase == .syncing || state.isLoggingOutOfficialSession)
            } else {
                Button {
                    openTaobaoAuth(isChallenge: false)
                } label: {
                    Text("登录同步")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
                .disabled(state.isLoggingOutOfficialSession)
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
                if record.source == .officialSync || record.source == .waybillSearch {
                    Text(record.source == .officialSync ? "官方同步" : "运单查得")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.tint)
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
                }
                if !isPickedUp && record.overdueLevel != .normal {
                    let isOverdue = record.overdueLevel == .overdue
                    Text(isOverdue ? "滞留预警 · 避免退回" : "已入库超 48 小时")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(isOverdue ? UjsSemanticColors.dangerTint : UjsSemanticColors.warningTint)
                }
            }

            let meta = [record.stationName, record.courier, record.shelfOrLocker, record.waybillNo]
                .filter { !$0.isEmpty }
                .joined(separator: " · ")
            if !meta.isEmpty {
                Text(meta)
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }

            if let latest = record.traces.first {
                let traceText = latest.formatTime.isEmpty
                    ? (latest.detail.isEmpty ? latest.actionDesc : latest.detail)
                    : "\(latest.formatTime) · \(latest.detail.isEmpty ? latest.actionDesc : latest.detail)"
                Text(traceText)
                    .font(.footnote)
                    .monospacedDigit()
                    .lineLimit(2)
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

            if !record.traces.isEmpty {
                DisclosureGroup("查看物流轨迹 (\(record.traces.count))") {
                    ParcelWaybillTimelineBlockView(traces: record.traces)
                        .padding(.top, UjsSpacing.xs)
                }
                .font(.footnote.weight(.semibold))
            }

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

                if !record.waybillNo.isEmpty {
                    Button {
                        model.onEvent(event: ParcelUiEventSearchWaybill(waybillNo: record.waybillNo))
                    } label: {
                        Image(systemName: "magnifyingglass")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel("查询运单物流")
                }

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

    private func openTaobaoAuth(isChallenge: Bool) {
        if isChallenge {
            authSheetItem = ParcelAuthSheetItem(
                url: ParcelWebPolicy.shared.TAOBAO_IDENTITY_URL,
                title: "淘宝安全验证"
            )
        } else {
            authSheetItem = ParcelAuthSheetItem(
                url: ParcelWebPolicy.shared.TAOBAO_LOGIN_URL,
                title: "淘宝账号授权登录"
            )
        }
    }

    private func handleLogoutIfNeeded(_ next: ParcelUiState) {
        guard case .content(let content) = onEnum(of: next),
              content.isLoggingOutOfficialSession,
              content.logoutRequestToken != 0 else { return }
        fallbackUrlItem = nil
        authSheetItem = nil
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
        if state.isLoggingOutOfficialSession { return "正在清除淘宝授权会话…" }
        switch state.nativeIdentityPhase {
        case .ready where state.nativeIdentity.isRenderable:
            return "淘宝动态身份码已就绪 · \(state.nativeIdentity.remainingSeconds)s 后自动换码 · 已提亮"
        case .expired:
            return state.nativeIdentityMessage ?? "身份码已过期，已自动隐藏旧码，请点击刷新"
        case .loginRequired:
            return state.nativeIdentityMessage ?? "登录淘宝后即可原生展示动态身份码，并自动同步待取包裹"
        case .riskControlFallback:
            return state.nativeIdentityMessage ?? "触发淘宝安全验证，完成后自动恢复原生展示"
        case .errorFallback:
            return state.nativeIdentityMessage ?? "网络连接异常，请检查网络后重试"
        default:
            return state.nativeIdentityMessage ?? "正在获取淘宝动态身份码…"
        }
    }

    private func identityBannerColor(_ state: ParcelUiStateContent) -> Color {
        switch state.nativeIdentityPhase {
        case .ready: return .accentColor
        case .expired, .riskControlFallback: return UjsSemanticColors.warningTint
        case .errorFallback: return UjsSemanticColors.dangerTint
        case .loginRequired: return .primary
        case .idle, .loading: return .secondary
        }
    }

    private func officialParcelsSubtitle(_ state: ParcelUiStateContent) -> String {
        switch state.officialSyncPhase {
        case .syncing:
            return state.officialSyncMessage ?? "正在自动提取待取包裹（含京东入站）…"
        case .ready:
            return state.officialSyncMessage ?? "已自动提取菜鸟驿站待取包裹（含京东入站）"
        case .loginRequired:
            return state.officialSyncMessage ?? "登录淘宝后将自动提取并原生展示待取包裹"
        case .fallbackH5, .error:
            return state.officialSyncMessage ?? "同步失败，请检查网络后点击右侧重试"
        case .idle:
            return state.hasNativeSession
                ? "支持自动提取菜鸟驿站待取包裹（含京东入站）"
                : "登录淘宝后自动提取待取包裹，无需再进网页"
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

private struct ParcelAuthSheetItem: Identifiable {
    let id = UUID().uuidString
    let url: String
    let title: String
}

private struct ParcelFallbackUrlItem: Identifiable {
    let id: String
    let url: String

    init(url: String) {
        self.url = url
        self.id = url
    }
}
