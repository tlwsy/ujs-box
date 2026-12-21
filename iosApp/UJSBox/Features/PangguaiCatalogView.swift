import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct PangguaiCatalogView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var locationBlocked = false

    let catalog: LaundryCatalog
    let openInAlipay: @MainActor (PangguaiHandoff) -> Void

    private var ready: Bool {
        !catalog.loading && catalog.errorMessage == nil && !catalog.options.isEmpty
    }

    private var directAvailable: Bool {
        ready && catalog.directPaymentAvailable && catalog.options.contains(where: { $0.supportsSinglePayment })
    }

    private var selected: LaundryServiceOption? {
        catalog.selected
    }

    private var canPaySelected: Bool {
        guard directAvailable, let selected else { return false }
        return selected.supportsSinglePayment
    }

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
                        Text(directAvailable ? "选择洗衣模式后即可用支付宝付款" : "点选模式查看实时价格")
                            .font(.footnote)
                    }
                    .textCase(nil)
                }

                if locationBlocked {
                    Section {
                        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                            Text("胖乖下单需要获取当前位置，请在系统设置中开启定位权限。")
                                .font(.footnote)
                                .foregroundStyle(UjsSemanticColors.dangerTint)
                            Button {
                                if let settingsURL = URL(string: UIApplication.openSettingsURLString) {
                                    openURL(settingsURL)
                                }
                            } label: {
                                Text("打开系统设置").frame(minHeight: UjsTouchTarget.minimum)
                            }
                        }
                    }
                }

                if ready && (!directAvailable || (selected != nil && !(selected?.supportsSinglePayment ?? false))) {
                    Section {
                        if let handoff = catalog.handoff {
                            Button { openInAlipay(handoff) } label: {
                                Label("用支付宝打开机身码", systemImage: "arrow.up.right.square")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton()
                        } else {
                            Label(
                                selected != nil && !(selected?.supportsSinglePayment ?? false)
                                    ? "该模式暂不支持直接下单，请用支付宝扫一扫启动。"
                                    : "暂不支持在此直接付款，请用支付宝扫一扫启动。",
                                systemImage: "qrcode.viewfinder"
                            )
                            .font(.subheadline)
                        }
                    } footer: {
                        if catalog.handoff != nil {
                            Text("跳转支付宝后请选择模式并付款。")
                        }
                    }
                }

                if catalog.canSetPickup, let option = selected {
                    Section {
                        ModeTimerButton(deviceName: catalog.deviceName, option: option)
                            .id(ObjectIdentifier(option))
                    } footer: {
                        Text("设置后将在预计结束前 3 分钟提醒取衣。")
                    }
                }
            }
            .listStyle(.insetGrouped)
            .ujsBottomBar {
                let notice = catalog.notice?.isEmpty == false ? catalog.notice : nil
                if notice != nil || canPaySelected {
                    VStack(spacing: UjsSpacing.sm) {
                        if let notice {
                            Label(notice, systemImage: "info.circle")
                                .font(.footnote)
                                .monospacedDigit()
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        if canPaySelected, let option = selected {
                            Button {
                                if PangguaiLocationAuthorizer.isDeniedOrRestricted {
                                    locationBlocked = true
                                } else {
                                    locationBlocked = false
                                    session.pangguaiViewModel.onEvent(
                                        event: PangguaiUiEventPayWithAlipay(
                                            option: option,
                                            cashier: PangguaiAlipayBridge.shared.makeCashier()
                                        )
                                    )
                                }
                            } label: {
                                Text("支付宝付款 \(option.priceText)")
                                    .font(.headline)
                                    .monospacedDigit()
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                            }
                            .ujsGlassButton(prominent: true)
                        }
                    }
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.vertical, UjsSpacing.md)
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
        let isSelected = selected === option
        return Button {
            locationBlocked = false
            session.pangguaiViewModel.onEvent(event: PangguaiUiEventSelectService(option: option))
        } label: {
            HStack(alignment: .firstTextBaseline, spacing: UjsSpacing.md) {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(isSelected ? Color.accentColor : Color.secondary)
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
                    if isSelected { priceStatus }
                }
            }
            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    @ViewBuilder
    private var priceStatus: some View {
        if catalog.checkingPrice {
            HStack(spacing: UjsSpacing.xs) {
                ProgressView().controlSize(.mini).accessibilityHidden(true)
                Text("正在核价…").font(.footnote).foregroundStyle(.secondary)
            }
        } else if let priceNotice = catalog.priceNotice, !priceNotice.isEmpty {
            Text(priceNotice).font(.footnote.weight(.medium)).monospacedDigit().foregroundStyle(Color.accentColor)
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
                Label("设置取衣提醒", systemImage: "bell.badge")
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
