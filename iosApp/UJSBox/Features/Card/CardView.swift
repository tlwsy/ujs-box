import SwiftUI
@preconcurrency import UJSBoxShared

struct CardView: View {
    @Environment(UjsSession.self) private var session
    @Environment(\.scenePhase) private var scenePhase
    let model: CardViewModel
    let onLogin: () -> Void

    @State private var uiState: CardUiState?
    @State private var isPaymentCodeModalOpen = false
    @State private var webAuthPresentation: CardWebAuthPresentation?
    @State private var rechargePresentation: CardRechargePresentation?
    @State private var showBalanceAlertSheet = false
    @State private var showElectricityAlertSheet = false
    @State private var feedbackTrigger = 0

    private var activeContent: CardUiStateContent? {
        guard let uiState, case .content(let content) = onEnum(of: uiState) else { return nil }
        return content
    }

    private var isPaymentCodePresented: Bool {
        guard let content = activeContent else { return false }
        if isPaymentCodeModalOpen { return true }
        if case .hidden = onEnum(of: content.paymentCode) { return false }
        return true
    }

    private var isDormPickerOpen: Bool {
        activeContent?.electricity.picker.isOpen == true
    }

    var body: some View {
        Group {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView(count: 3)

                case .signedOut:
                    UjsEmptyStateView(
                        systemImage: "creditcard",
                        title: "请先登录统一身份认证",
                        description: "登录后即可查看校园卡余额、账单、出示动态付款码并查询宿舍电费。",
                        actionTitle: "去登录",
                        onAction: onLogin
                    )

                case .cardAuthRequired(let auth):
                    VStack(spacing: UjsSpacing.md) {
                        UjsEmptyStateView(
                            systemImage: "creditcard",
                            title: "连接校园一卡通",
                            description: auth.reason.isEmpty ? "需要通过学校官方认证页完成一卡通会话授权，凭据仅加密保存在本机。" : auth.reason,
                            actionTitle: auth.canUseWebAuth ? "授权连接校园卡" : "重试连接"
                        ) {
                            feedbackTrigger += 1
                            model.onEvent(event: auth.canUseWebAuth ? CardUiEventStartWebAuth.shared : CardUiEventRefresh.shared)
                        }
                        if auth.canUseWebAuth {
                            Button {
                                feedbackTrigger += 1
                                model.onEvent(event: CardUiEventRefresh.shared)
                            } label: {
                                Text("重试静默连接")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .ujsGlassButton(prominent: false)
                        }
                    }

                case .empty(let empty):
                    UjsEmptyStateView(
                        systemImage: "creditcard",
                        title: "未查询到校园卡",
                        description: empty.message.isEmpty ? "当前账号下暂无可用校园卡信息。" : empty.message,
                        actionTitle: "刷新"
                    ) {
                        feedbackTrigger += 1
                        model.onEvent(event: CardUiEventRefresh.shared)
                    }

                case .error(let err):
                    let isAuth = isAuthExpired(err.error)
                    UjsErrorStateView(error: err.error, retryLabel: isAuth ? "重新认证" : "重试") {
                        feedbackTrigger += 1
                        if isAuth {
                            onLogin()
                        } else {
                            model.onEvent(event: CardUiEventRefresh.shared)
                        }
                    }

                case .vpnConflict(let conflict):
                    UjsVpnConflictStateView(
                        error: conflict.error,
                        onRetry: {
                            feedbackTrigger += 1
                            model.onEvent(event: CardUiEventRetryAfterVpnConflict.shared)
                        },
                        onIgnoreAndContinue: {
                            feedbackTrigger += 1
                            model.onEvent(event: CardUiEventIgnoreVpnConflictAndRetry.shared)
                        }
                    )

                case .content(let content):
                    CardContentView(
                        content: content,
                        model: model,
                        onOpenPaymentCode: {
                            isPaymentCodeModalOpen = true
                            model.onEvent(event: CardUiEventOpenPaymentCode.shared)
                        },
                        onOpenRecharge: { kind in
                            isPaymentCodeModalOpen = false
                            model.onEvent(event: CardUiEventOpenRecharge(kind: kind))
                        },
                        onOpenBalanceAlert: { showBalanceAlertSheet = true },
                        onOpenElectricityAlert: { showElectricityAlertSheet = true },
                        onFeedback: { feedbackTrigger += 1 },
                        onLogin: onLogin
                    )
                }
            } else {
                UjsLoadingSkeletonView(count: 3)
            }
        }
        .background(UjsSemanticColors.surfaceGrouped)
        .navigationTitle("校园卡")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let content = activeContent {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        feedbackTrigger += 1
                        if content.section == .electricity {
                            model.onEvent(event: CardUiEventRefreshElectricity.shared)
                        } else {
                            model.onEvent(event: CardUiEventRefresh.shared)
                        }
                    } label: {
                        Label("刷新", systemImage: "arrow.clockwise")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(content.isRefreshing)
                }
            }
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            model.onEvent(event: CardUiEventSetPaymentCodeForeground(active: phase == .active))
        }
        .onChange(of: session.pendingCardPaymentCode) { _, pending in
            if pending, let content = activeContent {
                consumePendingPaymentCode(for: content)
            }
        }
        .onDisappear {
            session.pendingCardPaymentCode = false
        }
        .task {
            for await next in model.state {
                guard !Task.isCancelled else { return }
                uiState = next
                if case .content(let content) = onEnum(of: next) {
                    consumePendingPaymentCode(for: content)
                } else {
                    isPaymentCodeModalOpen = false
                }
            }
        }
        .task {
            for await plan in model.webAuthPlan {
                guard !Task.isCancelled else { return }
                session.pruneCardLaunchPlans(activeAuth: plan, activeRecharge: model.rechargeLaunchPlan.value)
                if let plan, !session.isCardAuthPlanSettled(plan) {
                    let nextId = ObjectIdentifier(plan)
                    if webAuthPresentation?.id != nextId {
                        webAuthPresentation = CardWebAuthPresentation(plan: plan)
                    }
                } else {
                    webAuthPresentation = nil
                }
            }
        }
        .task {
            for await plan in model.rechargeLaunchPlan {
                guard !Task.isCancelled else { return }
                session.pruneCardLaunchPlans(activeAuth: model.webAuthPlan.value, activeRecharge: plan)
                if let plan, !session.isCardRechargeSettled(plan) {
                    let nextId = ObjectIdentifier(plan)
                    if rechargePresentation?.id != nextId {
                        rechargePresentation = CardRechargePresentation(plan: plan)
                    }
                } else {
                    rechargePresentation = nil
                }
            }
        }
        .fullScreenCover(isPresented: Binding(
            get: { isPaymentCodePresented },
            set: { open in
                if !open {
                    isPaymentCodeModalOpen = false
                    model.onEvent(event: CardUiEventClosePaymentCode.shared)
                }
            }
        )) {
            if let content = activeContent {
                CardPaymentCodeSheet(
                    paymentCode: content.paymentCode,
                    onSelectMethod: { id in model.onEvent(event: CardUiEventSelectCodeMethod(id: id)) },
                    onRefresh: { model.onEvent(event: CardUiEventOpenPaymentCode.shared) },
                    onDismiss: {
                        isPaymentCodeModalOpen = false
                        model.onEvent(event: CardUiEventClosePaymentCode.shared)
                    }
                )
            }
        }
        .sheet(isPresented: Binding(
            get: { isDormPickerOpen },
            set: { open in
                if !open { model.onEvent(event: CardUiEventCloseDormPicker.shared) }
            }
        )) {
            if let picker = activeContent?.electricity.picker {
                CardDormPickerSheet(
                    picker: picker,
                    onSelectOption: { id in model.onEvent(event: CardUiEventSelectDormOption(id: id)) },
                    onPreviousLevel: { model.onEvent(event: CardUiEventPreviousDormLevel.shared) },
                    onDismiss: { model.onEvent(event: CardUiEventCloseDormPicker.shared) }
                )
            }
        }
        .sheet(isPresented: $showBalanceAlertSheet) {
            if let content = activeContent {
                CardBalanceAlertSheet(
                    enabled: content.alertsEnabled,
                    thresholdFen: content.lowBalanceThresholdFen
                ) { enabled, fen in
                    showBalanceAlertSheet = false
                    model.onEvent(event: CardUiEventSetBalanceAlert(enabled: enabled, thresholdFen: fen))
                }
            }
        }
        .sheet(isPresented: $showElectricityAlertSheet) {
            if let elec = activeContent?.electricity {
                CardElectricityAlertSheet(
                    enabled: elec.alertsEnabled,
                    thresholdKwh: elec.lowElectricityThresholdKwh
                ) { enabled, kwh in
                    showElectricityAlertSheet = false
                    model.onEvent(event: CardUiEventSetElectricityAlert(enabled: enabled, thresholdKwh: kwh))
                }
            }
        }
        .fullScreenCover(item: $webAuthPresentation) { item in
            CardWebAuthSheet(
                plan: item.plan,
                isPlanActive: { model.webAuthPlan.value === item.plan },
                onComplete: { token in
                    session.markCardAuthPlanSettled(item.plan)
                    if webAuthPresentation?.id == item.id { webAuthPresentation = nil }
                    if model.webAuthPlan.value === item.plan {
                        model.onEvent(event: CardUiEventCompleteWebAuth(token: token))
                    }
                },
                onCancel: {
                    session.markCardAuthPlanSettled(item.plan)
                    if webAuthPresentation?.id == item.id { webAuthPresentation = nil }
                    if model.webAuthPlan.value === item.plan {
                        model.onEvent(event: CardUiEventCancelWebAuth.shared)
                    }
                }
            )
            .onDisappear {
                if !session.isCardAuthPlanSettled(item.plan) && model.webAuthPlan.value === item.plan {
                    session.markCardAuthPlanSettled(item.plan)
                    model.onEvent(event: CardUiEventCancelWebAuth.shared)
                }
            }
        }
        .fullScreenCover(item: $rechargePresentation) { item in
            CardRechargeWebSheet(
                plan: item.plan,
                isPlanActive: { model.rechargeLaunchPlan.value === item.plan }
            ) { capturedOrderId in
                if rechargePresentation?.id == item.id { rechargePresentation = nil }
                if model.rechargeLaunchPlan.value === item.plan {
                    model.onEvent(event: CardUiEventOnRechargeReturned(kind: item.plan.kind, capturedOrderId: capturedOrderId))
                }
            }
            .onDisappear {
                if !session.isCardRechargeSettled(item.plan) && model.rechargeLaunchPlan.value === item.plan {
                    let (didSettle, orderId) = session.settleCardRecharge(item.plan)
                    if didSettle {
                        model.onEvent(event: CardUiEventOnRechargeReturned(kind: item.plan.kind, capturedOrderId: orderId))
                    }
                }
            }
        }
        .sensoryFeedback(.impact(weight: .light), trigger: feedbackTrigger)
    }

    private func consumePendingPaymentCode(for content: CardUiStateContent) {
        guard session.pendingCardPaymentCode else { return }
        guard !content.isRefreshing else { return }
        session.pendingCardPaymentCode = false
        guard !content.isFromCache && !content.isBlocked else { return }
        isPaymentCodeModalOpen = true
        model.onEvent(event: CardUiEventOpenPaymentCode.shared)
    }

    private func isAuthExpired(_ error: DomainError) -> Bool {
        if case .authExpired = onEnum(of: error) { return true }
        return false
    }
}

private struct CardContentView: View {
    let content: CardUiStateContent
    let model: CardViewModel
    let onOpenPaymentCode: () -> Void
    let onOpenRecharge: (CardRechargeKind) -> Void
    let onOpenBalanceAlert: () -> Void
    let onOpenElectricityAlert: () -> Void
    let onFeedback: () -> Void
    let onLogin: () -> Void

    @Namespace private var bottomActions

    private var actionsDisabled: Bool { content.isFromCache || content.isRefreshing }

    var body: some View {
        VStack(spacing: 0) {
            Picker("校园卡分区", selection: Binding(
                get: { content.section },
                set: { next in
                    guard next != content.section else { return }
                    onFeedback()
                    model.onEvent(event: CardUiEventSelectSection(section: next))
                }
            )) {
                Text("概览").tag(CardSection.overview)
                Text("账单").tag(CardSection.bills)
                Text("电费").tag(CardSection.electricity)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.vertical, UjsSpacing.sm)

            ScrollView {
                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    if let notice = content.rechargeNotice, !notice.isEmpty {
                        HStack(spacing: UjsSpacing.sm) {
                            Text(notice)
                                .font(.footnote)
                            Spacer(minLength: 0)
                            Button {
                                model.onEvent(event: CardUiEventDismissRechargeNotice.shared)
                            } label: {
                                Text("知道了")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                        }
                        .padding(UjsSpacing.md)
                        .background(Color.accentColor.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                    }

                    switch content.section {
                    case .overview:
                        CardOverviewPaneView(
                            content: content,
                            model: model,
                            onOpenBalanceAlert: onOpenBalanceAlert,
                            onFeedback: onFeedback
                        )
                    case .bills:
                        CardBillsPaneView(
                            content: content,
                            model: model,
                            onFeedback: onFeedback,
                            onLogin: onLogin
                        )
                    case .electricity:
                        CardElectricityPaneView(
                            content: content,
                            model: model,
                            actionsDisabled: actionsDisabled,
                            onOpenRecharge: onOpenRecharge,
                            onOpenElectricityAlert: onOpenElectricityAlert,
                            onFeedback: onFeedback,
                            onLogin: onLogin
                        )
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .refreshable {
                if content.section == .electricity {
                    model.onEvent(event: CardUiEventRefreshElectricity.shared)
                } else {
                    model.onEvent(event: CardUiEventRefresh.shared)
                }
            }
        }
        .ujsBottomBar {
            if content.section == .overview {
                UjsGlassContainer(spacing: UjsSpacing.sm) {
                    HStack(spacing: UjsSpacing.sm) {
                        Button {
                            onFeedback()
                            onOpenPaymentCode()
                        } label: {
                            Label("出示付款码", systemImage: "qrcode")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)
                        .ujsGlassEffectID("card-pay-code", in: bottomActions)
                        .disabled(actionsDisabled || content.isBlocked)

                        Button {
                            onFeedback()
                            onOpenRecharge(.card)
                        } label: {
                            Label("官方充值", systemImage: "plus")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: false)
                        .ujsGlassEffectID("card-recharge", in: bottomActions)
                        .disabled(actionsDisabled)
                    }
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.vertical, UjsSpacing.sm)
                }
            }
        }
    }
}
