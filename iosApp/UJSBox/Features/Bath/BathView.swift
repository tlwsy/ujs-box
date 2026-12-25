import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

private enum BathFullScreenKind: Hashable {
    case logistics
    case dryer
}

private struct BathFullScreenRequest: Identifiable, Hashable {
    let kind: BathFullScreenKind
    let projectId: String?

    var id: String { "\(kind)-\(projectId ?? "")" }
}

private struct BathPrefixRequest: Identifiable, Hashable {
    let localOnly: Bool
    let projectId: String?

    var id: String { "\(localOnly ? "local" : "remote")-\(projectId ?? "")" }
}

struct BathView: View {
    let model: BathViewModel
    let onOpenQuzhiWater: () -> Void

    @State private var state: BathUiState?
    @State private var headline: BathHeadlineSnapshot?
    @State private var selectedSection = 0
    @State private var showLoginSheet = false
    @State private var prefixRequest: BathPrefixRequest?
    @State private var showDryerCandidateSheet = false
    @State private var showAlertSettingsSheet = false
    @State private var fullScreenRequest: BathFullScreenRequest?
    @State private var copiedBanner: String?
    @State private var feedbackTrigger = 0

    private var currentDashboard: BathDashboard? {
        guard let state else { return nil }
        return switch onEnum(of: state) {
        case .content(let value): value.data
        case .empty(let value): value.data
        case .error(let value): value.data
        case .loading, .maintenance: nil
        }
    }

    private var contentDashboard: BathDashboard? {
        guard let state, case .content(let value) = onEnum(of: state) else { return nil }
        return value.data
    }

    private func latestContentDashboard() -> BathDashboard? {
        guard case .content(let value) = onEnum(of: model.state.value) else { return nil }
        return value.data
    }

    private func resolveLiveFullScreen(
        for req: BathFullScreenRequest,
        in dash: BathDashboard?
    ) -> (title: String, subtitle: String, code: String)? {
        guard let dash else { return nil }
        switch req.kind {
        case .logistics:
            guard dash.logistics.selectedProjectId == req.projectId,
                  BathPresentation.isFreshDisplayableCode(
                    account: dash.logistics.account,
                    code: dash.logistics.code,
                    busy: dash.logistics.busy
                  ),
                  let code = dash.logistics.code.fullCode else { return nil }
            let projectLabel = dash.logistics.projects.first { $0.projectId == dash.logistics.selectedProjectId }?.label
            let subtitle = projectLabel.map { "趣智后勤 · \($0)" } ?? "趣智后勤洗浴"
            return ("洗浴使用码", subtitle, code)
        case .dryer:
            guard BathPresentation.isFreshDisplayableCode(
                account: dash.dryer.account,
                code: dash.dryer.code,
                busy: dash.dryer.busy
            ),
            let code = dash.dryer.code.fullCode else { return nil }
            return ("吹风机使用码", "趣智校园吹风机", code)
        }
    }

    var body: some View {
        Group {
            if let current = state {
                switch onEnum(of: current) {
                case .loading:
                    ScrollView {
                        UjsLoadingSkeletonView(count: 3)
                            .padding(UjsSpacing.lg)
                    }
                    .background(UjsSemanticColors.surfaceGrouped)

                case .maintenance(let value):
                    ScrollView {
                        UjsMaintenanceStateView(notice: value.notice)
                            .padding(UjsSpacing.lg)
                    }
                    .background(UjsSemanticColors.surfaceGrouped)

                case .empty(let value):
                    unauthenticatedView(dashboard: value.data)

                case .error(let value):
                    ScrollView {
                        VStack(spacing: UjsSpacing.md) {
                            UjsErrorStateView(error: value.error) {
                                model.onEvent(event: BathUiEventRefresh.shared)
                            }
                            Button {
                                showLoginSheet = true
                            } label: {
                                Text(value.data.logistics.account == .expired ? "重新登录趣智后勤" : "登录趣智后勤热水")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: true)
                            Button(action: onOpenQuzhiWater) {
                                Text("前往趣智饮水登录（吹风机）")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                        }
                        .padding(UjsSpacing.lg)
                    }
                    .background(UjsSemanticColors.surfaceGrouped)

                case .content(let value):
                    contentView(dashboard: value.data)
                }
            } else {
                ScrollView {
                    UjsLoadingSkeletonView(count: 3)
                        .padding(UjsSpacing.lg)
                }
                .background(UjsSemanticColors.surfaceGrouped)
            }
        }
        .navigationTitle("洗浴热水")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if currentDashboard != nil {
                    Button {
                        showAlertSettingsSheet = true
                    } label: {
                        Label("余额提醒", systemImage: headline?.isLowBalance == true ? "bell.badge.fill" : "slider.horizontal.3")
                            .foregroundStyle(headline?.isLowBalance == true ? UjsSemanticColors.warningTint : Color.accentColor)
                    }
                    Button {
                        feedbackTrigger += 1
                        model.onEvent(event: BathUiEventRefresh.shared)
                    } label: {
                        Label("刷新", systemImage: "arrow.clockwise")
                    }
                }
            }
        }
        .task {
            model.onEvent(event: BathUiEventLoadInitial.shared)
            for await value in model.state {
                guard !Task.isCancelled else { return }
                state = value
                reconcileSensitiveSheets(for: value)
            }
        }
        .task {
            for await value in model.headline {
                guard !Task.isCancelled else { return }
                headline = value
            }
        }
        .onDisappear {
            fullScreenRequest = nil
            prefixRequest = nil
            model.onEvent(event: BathUiEventCancelDryerCode.shared)
        }
        .sheet(isPresented: $showLoginSheet) {
            if let dash = currentDashboard {
                BathLogisticsLoginSheet(
                    logistics: dash.logistics,
                    onRequestSmsCode: { model.onEvent(event: BathUiEventRequestSmsCode(phone: $0)) },
                    onLoginWithSms: { model.onEvent(event: BathUiEventLoginWithSms(phone: $0, smsCode: $1)) },
                    onLoginWithPassword: { model.onEvent(event: BathUiEventLoginWithPassword(phone: $0, password: $1)) },
                    onDismiss: { showLoginSheet = false }
                )
            }
        }
        .sheet(item: $prefixRequest) { req in
            if let dash = contentDashboard,
               dash.logistics.account == .signedIn,
               dash.logistics.selectedProjectId == req.projectId {
                let projectLabel = dash.logistics.projects
                    .first { $0.projectId == req.projectId }?.label ?? ""
                BathPrefixEditorSheet(
                    localOnly: req.localOnly,
                    projectLabel: projectLabel,
                    suffix: dash.logistics.code.suffix,
                    busy: dash.logistics.busy,
                    onSubmit: { prefix in
                        if let latest = latestContentDashboard()?.logistics,
                           latest.account == .signedIn,
                           latest.selectedProjectId == req.projectId {
                            let localValid = !req.localOnly || (
                                !latest.code.isFromCache && !(latest.code.suffix?.isEmpty ?? true)
                            )
                            if localValid {
                                if req.localOnly {
                                    model.onEvent(event: BathUiEventSaveLocalPrefix(prefix: prefix))
                                } else {
                                    model.onEvent(event: BathUiEventSetPrefix(prefix: prefix))
                                }
                            }
                        }
                        prefixRequest = nil
                    },
                    onDismiss: { prefixRequest = nil }
                )
            }
        }
        .sheet(isPresented: $showDryerCandidateSheet, onDismiss: {
            model.onEvent(event: BathUiEventCancelDryerCode.shared)
        }) {
            if let dash = contentDashboard, dash.dryer.account == .signedIn {
                BathDryerCandidateSheet(
                    dryer: dash.dryer,
                    onGenerate: {
                        feedbackTrigger += 1
                        model.onEvent(event: BathUiEventGenerateDryerCode.shared)
                    },
                    onConfirm: {
                        feedbackTrigger += 1
                        model.onEvent(event: BathUiEventConfirmDryerCode.shared)
                        showDryerCandidateSheet = false
                    },
                    onDismiss: {
                        showDryerCandidateSheet = false
                        model.onEvent(event: BathUiEventCancelDryerCode.shared)
                    }
                )
            }
        }
        .sheet(isPresented: $showAlertSettingsSheet) {
            if let dash = currentDashboard {
                BathAlertSettingsSheet(
                    alerts: dash.alerts,
                    onSave: { enabled, threshold in
                        model.onEvent(event: BathUiEventUpdateAlerts(
                            alertsEnabled: enabled,
                            lowBalanceThresholdFen: threshold
                        ))
                    },
                    onDismiss: { showAlertSettingsSheet = false }
                )
            }
        }
        .fullScreenCover(item: $fullScreenRequest) { req in
            if let live = resolveLiveFullScreen(for: req, in: contentDashboard) {
                BathFullScreenCodeSheet(
                    title: live.title,
                    subtitle: live.subtitle,
                    codeValue: live.code,
                    onCopy: { copyLatestFreshCode(kind: req.kind, expectedProjectId: req.projectId) },
                    onDismiss: { fullScreenRequest = nil }
                )
            }
        }
        .sensoryFeedback(.impact(weight: .light), trigger: feedbackTrigger)
    }

    private func unauthenticatedView(dashboard: BathDashboard) -> some View {
        ScrollView {
            VStack(spacing: UjsSpacing.lg) {
                UjsEmptyStateView(
                    systemImage: "shower",
                    title: "洗浴与吹风使用码",
                    description: "江大洗浴热水使用「趣智后勤」独立账号，吹风机使用「趣智校园」账号（与胖乖体系独立）。登录任意一端即可开始使用。",
                    actionTitle: "登录趣智后勤热水"
                ) {
                    showLoginSheet = true
                }

                VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                    Text("吹风机使用码（趣智校园）")
                        .font(.headline)
                    Text("需登录趣智校园账号（与后勤热水账号独立）。前往趣智饮水登录后，本页将自动同步吹风机使用码与当月记录。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Button(action: onOpenQuzhiWater) {
                        Text("前往趣智饮水登录")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                }
                .padding(UjsSpacing.lg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))

                if dashboard.logistics.smsSent {
                    Text("后勤短信验证码已发送，请点击「登录趣智后勤热水」输入验证码。")
                        .font(.footnote)
                        .foregroundStyle(.tint)
                }
            }
            .padding(UjsSpacing.lg)
        }
        .background(UjsSemanticColors.surfaceGrouped)
    }

    private func contentView(dashboard: BathDashboard) -> some View {
        VStack(spacing: 0) {
            Picker("内容切换", selection: $selectedSection) {
                Text("使用码").tag(0)
                Text("余额账单").tag(1)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.vertical, UjsSpacing.sm)

            if let copiedBanner {
                Label(copiedBanner, systemImage: "checkmark.circle.fill")
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(UjsSemanticColors.successTint)
                    .padding(.bottom, UjsSpacing.xs)
            }

            ScrollView {
                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    if selectedSection == 0 {
                        codesSection(dashboard: dashboard)
                    } else {
                        ledgerSection(dashboard: dashboard)
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .refreshable {
                model.onEvent(event: BathUiEventRefresh.shared)
            }
        }
        .background(UjsSemanticColors.surfaceGrouped)
    }

    @ViewBuilder
    private func codesSection(dashboard: BathDashboard) -> some View {
        BathLogisticsCodeCardView(
            logistics: dashboard.logistics,
            alerts: dashboard.alerts,
            onLogin: { showLoginSheet = true },
            onSignOut: { model.onEvent(event: BathUiEventSignOutLogistics.shared) },
            onRefresh: { model.onEvent(event: BathUiEventRefresh.shared) },
            onSelectProject: { model.onEvent(event: BathUiEventSelectProject(projectId: $0)) },
            onToggleEnabled: {
                feedbackTrigger += 1
                model.onEvent(event: BathUiEventSetBathEnabled(enabled: $0))
            },
            onSetPrefix: {
                prefixRequest = BathPrefixRequest(localOnly: false, projectId: dashboard.logistics.selectedProjectId)
            },
            onSaveLocalPrefix: {
                prefixRequest = BathPrefixRequest(localOnly: true, projectId: dashboard.logistics.selectedProjectId)
            },
            onCopyCode: {
                copyLatestFreshCode(kind: .logistics, expectedProjectId: dashboard.logistics.selectedProjectId)
            },
            onShowFullScreenCode: {
                fullScreenRequest = BathFullScreenRequest(
                    kind: .logistics,
                    projectId: dashboard.logistics.selectedProjectId
                )
            }
        )

        BathDryerCodeCardView(
            dryer: dashboard.dryer,
            alerts: dashboard.alerts,
            onOpenQuzhiWater: onOpenQuzhiWater,
            onRefresh: { model.onEvent(event: BathUiEventRefreshDryer.shared) },
            onToggleEnabled: {
                feedbackTrigger += 1
                model.onEvent(event: BathUiEventSetDryerEnabled(enabled: $0))
            },
            onOpenCandidateSheet: { showDryerCandidateSheet = true },
            onCopyCode: { copyLatestFreshCode(kind: .dryer, expectedProjectId: nil) },
            onShowFullScreenCode: {
                fullScreenRequest = BathFullScreenRequest(kind: .dryer, projectId: nil)
            }
        )
    }

    @ViewBuilder
    private func ledgerSection(dashboard: BathDashboard) -> some View {
        BathBalanceSummaryCardView(
            logistics: dashboard.logistics,
            dryer: dashboard.dryer,
            alerts: dashboard.alerts,
            onOpenAlertSettings: { showAlertSettingsSheet = true }
        )

        if dashboard.logistics.account == .signedIn {
            let synced = BathPresentation.formatSyncedTime(dashboard.logistics.ledger.lastSyncedEpochMillis?.int64Value)
            let note = [
                dashboard.logistics.ledger.isFromCache ? "离线缓存（仅第 1 页）" : nil,
                synced.map { "同步于 \($0)" },
            ].compactMap { $0 }.joined(separator: " · ")

            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text("趣智后勤洗浴账单")
                    .font(.headline)
                if !note.isEmpty {
                    Text(note)
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }

            if dashboard.logistics.ledger.bills.isEmpty {
                Text("暂无后勤洗浴消费或充值记录。")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .padding(UjsSpacing.lg)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(dashboard.logistics.ledger.bills.enumerated()), id: \.offset) { index, bill in
                        if index > 0 { Divider() }
                        BathBillRowView(bill: bill)
                    }
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.xs)
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))

                if dashboard.logistics.ledger.hasMore && !dashboard.logistics.ledger.isFromCache {
                    Button {
                        model.onEvent(event: BathUiEventLoadMoreBills.shared)
                    } label: {
                        Text(dashboard.logistics.busy ? "正在加载…" : "加载更多后勤记录")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                    .disabled(dashboard.logistics.busy)
                }
            }
        }

        if dashboard.dryer.account == .signedIn {
            let synced = BathPresentation.formatSyncedTime(dashboard.dryer.ledger.lastSyncedEpochMillis?.int64Value)
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text("趣智校园本月吹风 / 热水记录")
                    .font(.headline)
                if let synced {
                    Text("同步于 \(synced) · 仅含趣智校园设备（不含胖乖）")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }

            if dashboard.dryer.ledger.bills.isEmpty {
                Text("本月暂无趣智校园吹风机或热水器消费记录。")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .padding(UjsSpacing.lg)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(dashboard.dryer.ledger.bills.enumerated()), id: \.offset) { index, bill in
                        if index > 0 { Divider() }
                        BathBillRowView(bill: bill)
                    }
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.xs)
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            }
        }
    }

    private func copyLatestFreshCode(kind: BathFullScreenKind, expectedProjectId: String?) {
        let req = BathFullScreenRequest(kind: kind, projectId: expectedProjectId)
        guard let live = resolveLiveFullScreen(for: req, in: latestContentDashboard()) else { return }
        UIPasteboard.general.string = live.code
        feedbackTrigger += 1
        copiedBanner = "已复制\(live.title)"
        Task {
            try? await Task.sleep(for: .seconds(2))
            if !Task.isCancelled { copiedBanner = nil }
        }
    }

    private func reconcileSensitiveSheets(for nextState: BathUiState) {
        switch onEnum(of: nextState) {
        case .maintenance:
            showLoginSheet = false
            prefixRequest = nil
            showDryerCandidateSheet = false
            showAlertSettingsSheet = false
            fullScreenRequest = nil
            return
        case .loading:
            showLoginSheet = false
            showAlertSettingsSheet = false
            prefixRequest = nil
            showDryerCandidateSheet = false
            fullScreenRequest = nil
            return
        case .empty(let value):
            if value.data.logistics.account == .signedIn { showLoginSheet = false }
            prefixRequest = nil
            showDryerCandidateSheet = false
            fullScreenRequest = nil
            return
        case .error(let value):
            if value.data.logistics.account == .signedIn { showLoginSheet = false }
            prefixRequest = nil
            showDryerCandidateSheet = false
            fullScreenRequest = nil
            return
        case .content(let value):
            let dash = value.data
            if dash.logistics.account == .signedIn {
                showLoginSheet = false
            }
            if let req = prefixRequest {
                let matches = dash.logistics.account == .signedIn &&
                    dash.logistics.selectedProjectId == req.projectId
                let localValid = !req.localOnly || (
                    !dash.logistics.code.isFromCache && !(dash.logistics.code.suffix?.isEmpty ?? true)
                )
                if !matches || !localValid {
                    prefixRequest = nil
                }
            }
            if dash.dryer.account != .signedIn {
                showDryerCandidateSheet = false
            }
            if let req = fullScreenRequest, resolveLiveFullScreen(for: req, in: dash) == nil {
                fullScreenRequest = nil
            }
        }
    }
}
