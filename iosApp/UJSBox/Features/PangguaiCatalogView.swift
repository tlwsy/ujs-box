import SwiftUI
@preconcurrency import UJSBoxShared

struct PangguaiCatalogView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.dismiss) private var dismiss

    let catalog: LaundryCatalog
    let openInAlipay: @MainActor (PangguaiHandoff) -> Void

    var body: some View {
        NavigationStack {
            List {
                Section {
                    modes
                } header: {
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        Label(catalog.deviceName, systemImage: "list.bullet.rectangle")
                            .font(.headline)
                            .monospacedDigit()
                            .foregroundStyle(.primary)
                        Text("点选模式查看实时价格")
                            .font(.footnote)
                    }
                    .textCase(nil)
                }

                Section {
                    if let handoff = catalog.handoff {
                        Button { openInAlipay(handoff) } label: {
                            Label("用支付宝打开机身码", systemImage: "arrow.up.right.square")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton()
                    } else {
                        Label("如需启动设备，请用支付宝「扫一扫」扫描机身码。", systemImage: "qrcode.viewfinder")
                            .font(.subheadline)
                    }
                } footer: {
                    Text("跳转支付宝后请选择模式并付款。")
                }

                if catalog.canSetPickup, let option = catalog.selected {
                    Section {
                        ModeTimerButton(deviceName: catalog.deviceName, option: option)
                            .id(ObjectIdentifier(option))
                    } footer: {
                        Text("设置后将在预计结束前 3 分钟提醒取衣。")
                    }
                }
            }
            .listStyle(.insetGrouped)
            .safeAreaInset(edge: .bottom) {
                if let notice = catalog.notice, !notice.isEmpty {
                    Label(notice, systemImage: "info.circle")
                        .font(.footnote)
                        .monospacedDigit()
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, UjsSpacing.lg)
                        .padding(.vertical, UjsSpacing.md)
                        .background(UjsSemanticColors.surfaceSecondary)
                }
            }
            .navigationTitle("模式与价格")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button { dismiss() } label: {
                        Text("关闭").frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var modes: some View {
        if catalog.loading {
            UjsLoadingSkeletonView(count: 2)
                .accessibilityLabel("正在加载模式与价格")
        } else if let message = catalog.errorMessage {
            ContentUnavailableView {
                Label("无法加载模式与价格", systemImage: "exclamationmark.triangle")
            } description: {
                Text(message)
            } actions: {
                Button {
                    session.pangguaiViewModel.onEvent(event: PangguaiUiEventOpenCatalog(deviceId: catalog.deviceId))
                } label: {
                    Text("重试").frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton()
            }
        } else if catalog.options.isEmpty {
            ContentUnavailableView("暂无可选模式", systemImage: "list.bullet")
        } else {
            ForEach(catalog.options, id: \.self) { option in
                modeRow(option)
            }
        }
    }

    private func modeRow(_ option: LaundryServiceOption) -> some View {
        let selected = catalog.selected === option
        return Button {
            session.pangguaiViewModel.onEvent(event: PangguaiUiEventSelectService(option: option))
        } label: {
            HStack(alignment: .firstTextBaseline, spacing: UjsSpacing.md) {
                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(selected ? Color.accentColor : Color.secondary)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    LabeledContent {
                        Text(option.priceText).font(.headline).monospacedDigit().foregroundStyle(.primary)
                    } label: {
                        Text(option.title).font(.headline).monospacedDigit()
                        if !option.durationText.isEmpty {
                            Text(option.durationText).font(.subheadline).monospacedDigit().foregroundStyle(.secondary)
                        }
                    }
                    if !option.detailText.isEmpty {
                        Text(option.detailText).font(.footnote).monospacedDigit().foregroundStyle(.secondary)
                    }
                    if selected { priceStatus }
                }
            }
            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    @ViewBuilder
    private var priceStatus: some View {
        if catalog.checkingPrice {
            HStack(spacing: UjsSpacing.xs) {
                ProgressView().controlSize(.mini).accessibilityHidden(true)
                Text("正在核价…").font(.footnote).foregroundStyle(.secondary)
            }
        } else if let priceNotice = catalog.priceNotice, !priceNotice.isEmpty {
            Text(priceNotice).font(.footnote.weight(.medium)).monospacedDigit()
        }
    }
}

private struct ModeTimerButton: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.scenePhase) private var scenePhase
    @State private var requestingPermission = false
    @State private var permissionIssue: PangguaiNotifications.Issue?
    @State private var confirmStart = false

    let deviceName: String
    let option: LaundryServiceOption

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            Button { requestingPermission = true } label: {
                Label("设置预计取衣提醒", systemImage: "bell.badge")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderless)
            .alert("开启取衣提醒？", isPresented: $confirmStart) {
                Button("开始计时") {
                    session.pangguaiViewModel.onEvent(event: PangguaiUiEventStartModeTimer(option: option))
                }
                Button("取消", role: .cancel) { }
            } message: {
                Text("将按「\(option.title)」（\(option.durationText)）开始倒计时，结束前 3 分钟提醒你取衣。")
            }
            if let permissionIssue {
                PangguaiNotificationNotice(issue: permissionIssue) { requestingPermission = true }
            }
        }
        .disabled(requestingPermission)
        .task(id: scenePhase) {
            guard scenePhase == .active, permissionIssue == .denied else { return }
            if await PangguaiNotifications.isAuthorized(), !Task.isCancelled { permissionIssue = nil }
        }
        .task(id: requestingPermission) {
            guard requestingPermission else { return }
            let issue = await PangguaiNotifications.requestPermission()
            guard !Task.isCancelled else { return }
            requestingPermission = false
            permissionIssue = issue
            confirmStart = issue == nil
        }
    }
}
