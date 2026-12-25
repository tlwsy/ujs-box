import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct ParcelView: View {
    @Environment(\.scenePhase) private var scenePhase
    @Environment(UjsSession.self) private var session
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
                ParcelPickupCodesPaneView(
                    state: state,
                    onEvent: { model.onEvent(event: $0) },
                    onOpenTaobaoAuth: { openTaobaoAuth(isChallenge: $0) },
                    onOpenSmsImport: { showSmsImportSheet = true },
                    onOpenAddManual: { editorItem = ParcelEditorItem(record: nil) },
                    onEditRecord: { editorItem = ParcelEditorItem(record: $0) },
                    onConfirmClearPickedUp: { showClearPickedUpConfirm = true }
                )
            case .identityCode:
                ParcelIdentityPaneView(
                    state: state,
                    scenePhase: scenePhase,
                    onEvent: { model.onEvent(event: $0) },
                    onOpenTaobaoAuth: { openTaobaoAuth(isChallenge: $0) },
                    onConfirmLogout: { showLogoutConfirm = true }
                )
            }
        }
        .background(UjsSemanticColors.surfaceGrouped)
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
