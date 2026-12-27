import SwiftUI
import UIKit
import UserNotifications
@preconcurrency import UJSBoxShared

struct FeedbackView: View {
    @Environment(\.openURL) private var openURL
    let model: FeedbackViewModel

    @State private var listState: FeedbackListUiState = FeedbackListUiStateLoading.shared
    @State private var composerState: FeedbackComposerUiState?
    @State private var detailState: FeedbackDetailUiState?
    @State private var relaySettings: FeedbackRelaySettingsState?
    @State private var summaryState: FeedbackWatchUiState = FeedbackWatchUiState(
        ready: false,
        unreadCount: 0,
        pendingOutboxCount: 0,
        activeTicketCount: 0,
        shouldRunBackgroundChecks: false,
        recommendedIntervalMinutes: 60,
        lastSyncedAtEpochMillis: nil
    )
    @State private var showComposer = false
    @State private var notificationStatus: UNAuthorizationStatus = .authorized

    private var maintenanceNotice: MaintenanceNotice? {
        if case .maintenance(let maintenance) = onEnum(of: listState) {
            return maintenance.notice
        }
        return nil
    }

    var body: some View {
        Group {
            if let notice = maintenanceNotice {
                UjsMaintenanceStateView(notice: notice)
            } else if let activeDetail = detailState {
                FeedbackDetailView(model: model, state: activeDetail)
                    .toolbar {
                        ToolbarItem(placement: .topBarLeading) {
                            Button {
                                model.onEvent(event: FeedbackUiEventCloseDetail.shared)
                            } label: {
                                Label("返回列表", systemImage: "chevron.backward")
                            }
                        }
                    }
                    .navigationBarBackButtonHidden(true)
            } else {
                listContent
            }
        }
        .navigationTitle((maintenanceNotice != nil || detailState == nil) ? "意见反馈" : "反馈详情")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if maintenanceNotice == nil && detailState == nil {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showComposer = true
                    } label: {
                        Image(systemName: "square.and.pencil")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel("新建反馈")
                }
            }
        }
        .sheet(isPresented: $showComposer) {
            if let composerState {
                FeedbackComposerSheetView(model: model, state: composerState)
            }
        }
        .onChange(of: maintenanceNotice != nil) { _, isMaintenance in
            if isMaintenance {
                showComposer = false
            }
        }
        .sensoryFeedback(.success, trigger: composerState?.lastEnqueuedLocalId)
        .task {
            model.onEvent(event: FeedbackUiEventSetDeviceInfo(info: FeedbackPresentation.currentDeviceInfo()))
            model.onEvent(event: FeedbackUiEventLoadInitial.shared)
            FeedbackWatchBridge.clearDeliveredNotifications()
            notificationStatus = await FeedbackWatchBridge.notificationAuthorizationStatus()
        }
        .task {
            for await value in model.listState {
                guard !Task.isCancelled else { return }
                listState = value
            }
        }
        .task {
            for await value in model.composerState {
                guard !Task.isCancelled else { return }
                composerState = value
            }
        }
        .task {
            for await value in model.detailState {
                guard !Task.isCancelled else { return }
                detailState = value
            }
        }
        .task {
            for await value in model.relaySettings {
                guard !Task.isCancelled else { return }
                relaySettings = value
            }
        }
        .task {
            for await value in model.summaryState {
                guard !Task.isCancelled else { return }
                summaryState = value
            }
        }
    }

    @ViewBuilder
    private var listContent: some View {
        switch onEnum(of: listState) {
        case .loading:
            UjsLoadingSkeletonView()

        case .maintenance(let maintenance):
            UjsMaintenanceStateView(notice: maintenance.notice)

        case .error(let failure):
            VStack(spacing: UjsSpacing.md) {
                UjsErrorStateView(
                    error: FeedbackPresentation.domainError(for: failure.error),
                    messageOverride: failure.error.message,
                    onRetry: { model.onEvent(event: FeedbackUiEventRefresh.shared) }
                )
                Button {
                    showComposer = true
                } label: {
                    Label("离线新建反馈", systemImage: "square.and.pencil")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton()
            }

        case .empty:
            VStack(spacing: UjsSpacing.md) {
                UjsEmptyStateView(
                    systemImage: "bubble.left.and.exclamationmark.bubble.right",
                    title: "暂无反馈记录",
                    description: (relaySettings?.relayConfigured == true)
                        ? "离线也可填写，联网后自动同步。"
                        : "可先离线暂存，或直接前往 GitHub 反馈。",
                    actionTitle: "新建反馈",
                    onAction: { showComposer = true }
                )
                if relaySettings?.relayConfigured == false,
                   let rawUrl = relaySettings?.fallbackGitHubUrl,
                   let url = URL(string: rawUrl) {
                    Button {
                        openURL(url)
                    } label: {
                        Label("前往 GitHub", systemImage: "arrow.up.right.square")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton()
                }
            }

        case .content(let content):
            List {
                if relaySettings?.relayConfigured == false {
                    if notificationStatus == .notDetermined || notificationStatus == .denied {
                    Section {
                        HStack(spacing: UjsSpacing.sm) {
                            Text("开启通知以接收维护者回复提醒。")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            Spacer(minLength: 0)
                            Button("开启通知") {
                                if notificationStatus == .notDetermined {
                                    Task {
                                        notificationStatus = await FeedbackWatchBridge.requestNotificationAuthorization()
                                    }
                                } else if let settingsUrl = URL(string: UIApplication.openSettingsURLString) {
                                    openURL(settingsUrl)
                                }
                            }
                            .font(.footnote.weight(.semibold))
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .buttonStyle(.borderless)
                        }
                    }
                }

                Section {
                        HStack(spacing: UjsSpacing.sm) {
                            Text("中继暂未配置，反馈已保存在本机。")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            Spacer(minLength: 0)
                            if let rawUrl = relaySettings?.fallbackGitHubUrl,
                               let url = URL(string: rawUrl) {
                                Button("GitHub") {
                                    openURL(url)
                                }
                                .font(.footnote.weight(.semibold))
                                .frame(minHeight: UjsTouchTarget.minimum)
                                .buttonStyle(.borderless)
                            }
                        }
                    }
                }

                if let error = content.error {
                    if notificationStatus == .notDetermined || notificationStatus == .denied {
                    Section {
                        HStack(spacing: UjsSpacing.sm) {
                            Text("开启通知以接收维护者回复提醒。")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            Spacer(minLength: 0)
                            Button("开启通知") {
                                if notificationStatus == .notDetermined {
                                    Task {
                                        notificationStatus = await FeedbackWatchBridge.requestNotificationAuthorization()
                                    }
                                } else if let settingsUrl = URL(string: UIApplication.openSettingsURLString) {
                                    openURL(settingsUrl)
                                }
                            }
                            .font(.footnote.weight(.semibold))
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .buttonStyle(.borderless)
                        }
                    }
                }

                Section {
                        HStack(spacing: UjsSpacing.sm) {
                            Text(error.message)
                                .font(.footnote)
                                .foregroundStyle(UjsSemanticColors.dangerTint)
                            Spacer(minLength: 0)
                            Button("重试") {
                                model.onEvent(event: FeedbackUiEventRefresh.shared)
                            }
                            .font(.footnote.weight(.semibold))
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .buttonStyle(.borderless)
                        }
                    }
                }

                if notificationStatus == .notDetermined || notificationStatus == .denied {
                    Section {
                        HStack(spacing: UjsSpacing.sm) {
                            Text("开启通知以接收维护者回复提醒。")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            Spacer(minLength: 0)
                            Button("开启通知") {
                                if notificationStatus == .notDetermined {
                                    Task {
                                        notificationStatus = await FeedbackWatchBridge.requestNotificationAuthorization()
                                    }
                                } else if let settingsUrl = URL(string: UIApplication.openSettingsURLString) {
                                    openURL(settingsUrl)
                                }
                            }
                            .font(.footnote.weight(.semibold))
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .buttonStyle(.borderless)
                        }
                    }
                }

                Section {
                    ForEach(content.tickets, id: \.localId) { ticket in
                        Button {
                            model.onEvent(event: FeedbackUiEventOpenDetail(id: ticket.localId))
                        } label: {
                            FeedbackTicketCardView(
                                ticket: ticket,
                                onRetry: {
                                    model.onEvent(event: FeedbackUiEventRetrySubmission(localId: ticket.localId))
                                }
                            )
                        }
                        .buttonStyle(.plain)
                    }
                } header: {
                    if summaryState.pendingOutboxCount > 0 {
                        Text("待同步 \(summaryState.pendingOutboxCount) 项")
                            .monospacedDigit()
                    }
                }
            }
            .listStyle(.insetGrouped)
            .refreshable {
                model.onEvent(event: FeedbackUiEventRefresh.shared)
            }
        }
    }
}
