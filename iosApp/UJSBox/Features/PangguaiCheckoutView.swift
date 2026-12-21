import SwiftUI
@preconcurrency import UJSBoxShared

struct PangguaiCheckoutView: View {
    let checkout: WasherCheckout
    let onEvent: (any PangguaiUiEvent) -> Void

    private var stage: WasherCheckoutStage { checkout.stage }

    private var isBusy: Bool {
        stage == .preparing || stage == .cashier || stage == .checking
    }

    private var stageTitle: String {
        switch stage {
        case .preparing: "正在下单"
        case .cashier: "正在打开支付宝"
        case .checking: "正在确认结果"
        case .paid: "付款成功"
        case .pending: "订单待支付"
        case .cancelled: "订单已关闭"
        case .failed: "下单未成功"
        }
    }

    private var stageSymbol: String {
        switch stage {
        case .preparing, .cashier, .checking: "hourglass"
        case .paid: "checkmark.circle.fill"
        case .pending: "clock.badge.exclamationmark"
        case .cancelled: "xmark.circle"
        case .failed: "exclamationmark.triangle.fill"
        }
    }

    private var stageTint: Color {
        switch stage {
        case .paid: UjsSemanticColors.successTint
        case .pending: UjsSemanticColors.warningTint
        case .failed: UjsSemanticColors.dangerTint
        case .cancelled: .secondary
        case .preparing, .cashier, .checking: .accentColor
        }
    }

    private var modeSummary: String {
        [checkout.modeName, checkout.durationText]
            .filter { !$0.isEmpty }
            .joined(separator: " · ")
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: UjsSpacing.xl) {
                VStack(spacing: UjsSpacing.md) {
                    if isBusy {
                        ProgressView()
                            .controlSize(.large)
                            .padding(.top, UjsSpacing.md)
                    } else {
                        Image(systemName: stageSymbol)
                            .font(.largeTitle)
                            .imageScale(.large)
                            .foregroundStyle(stageTint)
                            .padding(.top, UjsSpacing.md)
                            .accessibilityHidden(true)
                    }

                    Text(stageTitle)
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(stage == .failed ? UjsSemanticColors.dangerTint : .primary)

                    Text(checkout.priceText)
                        .font(.largeTitle.bold())
                        .monospacedDigit()

                    VStack(spacing: UjsSpacing.xs) {
                        Text(checkout.deviceName)
                            .font(.headline)
                            .monospacedDigit()
                        if !modeSummary.isEmpty {
                            Text(modeSummary)
                                .font(.subheadline)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                .frame(maxWidth: .infinity)

                Divider()

                Text(checkout.message)
                    .font(.body)
                    .monospacedDigit()
                    .foregroundStyle(stage == .failed ? UjsSemanticColors.dangerTint : .primary)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)

                Spacer(minLength: 0)

                actions
            }
            .padding(UjsSpacing.xl)
            .navigationTitle("付款")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if !isBusy {
                    ToolbarItem(placement: .cancellationAction) {
                        Button {
                            onEvent(PangguaiUiEventDismissCheckout(checkout: checkout))
                        } label: {
                            Text("关闭").frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                    }
                }
            }
        }
        .interactiveDismissDisabled(isBusy)
    }

    @ViewBuilder
    private var actions: some View {
        if isBusy {
            EmptyView()
        } else if stage == .pending && (checkout.canResume || checkout.canCheck || checkout.canCancel) {
            VStack(spacing: UjsSpacing.md) {
                if checkout.canResume {
                    Button {
                        onEvent(PangguaiUiEventResumePayment(
                            checkout: checkout,
                            cashier: PangguaiAlipayBridge.shared.makeCashier()
                        ))
                    } label: {
                        Text("继续付款")
                            .font(.headline)
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                    }
                    .ujsGlassButton(prominent: true)
                }

                if checkout.canCheck {
                    Button {
                        onEvent(PangguaiUiEventCheckPayment(checkout: checkout))
                    } label: {
                        Text("刷新状态")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: !checkout.canResume)
                }

                if checkout.canCancel {
                    Button(role: .destructive) {
                        onEvent(PangguaiUiEventCancelPayment(checkout: checkout))
                    } label: {
                        Text("取消订单")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.borderless)
                }
            }
        } else {
            Button {
                onEvent(PangguaiUiEventDismissCheckout(checkout: checkout))
            } label: {
                Text(stage == .paid ? "完成" : "关闭")
                    .font(.headline)
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
            }
            .ujsGlassButton(prominent: true)
        }
    }
}
