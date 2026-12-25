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
                        onFeedback: { feedbackTrigger += 1 }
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
        .task {
            for await next in model.state {
                guard !Task.isCancelled else { return }
                uiState = next
                if case .content = onEnum(of: next) {
                    // Preserve modal visibility across background/foreground transitions.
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
                        overviewSection
                    case .bills:
                        billsSection
                    case .electricity:
                        electricitySection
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

    @ViewBuilder
    private var overviewSection: some View {
        if content.cards.count > 1 {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: UjsSpacing.sm) {
                    ForEach(content.cards, id: \.id) { card in
                        let selected = card.id == content.selectedCard.id
                        Button {
                            onFeedback()
                            model.onEvent(event: CardUiEventSelectCard(id: card.id))
                        } label: {
                            Text(card.name)
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .tint(selected ? .accentColor : .secondary)
                        .buttonBorderShape(.capsule)
                    }
                }
            }
        }

        balanceCard
        dormSummaryCard
        recentBillsPreviewCard
    }

    private var balanceCard: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(content.selectedCard.name.isEmpty ? "校园卡" : content.selectedCard.name)
                        .font(.headline)
                    let identity = [content.selectedCard.maskedOwner, content.selectedCard.maskedNumber]
                        .filter { !$0.isEmpty }
                        .joined(separator: " · ")
                    if !identity.isEmpty {
                        Text(identity)
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer()
                Button {
                    onOpenBalanceAlert()
                } label: {
                    Image(systemName: "slider.horizontal.3")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("低余额提醒设置")
            }

            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text("当前可用余额")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Text(content.displayBalanceFen.map { "¥ \(cardFormatYuan($0.int64Value))" } ?? "—")
                    .font(.largeTitle.bold())
                    .monospacedDigit()
                    .privacySensitive()
            }

            HStack(spacing: UjsSpacing.sm) {
                if let elec = content.electronicBalanceFen {
                    subBalanceTile(title: "电子账户", amount: "¥ \(cardFormatYuan(elec.int64Value))")
                }
                if let phys = content.physicalBalanceFen {
                    let unsettledNote: String
                    if let unsettled = content.unsettledFen, unsettled.int64Value != 0 {
                        unsettledNote = "实体卡（含未结算 ¥\(cardFormatYuan(unsettled.int64Value))）"
                    } else {
                        unsettledNote = "实体卡"
                    }
                    subBalanceTile(title: unsettledNote, amount: "¥ \(cardFormatYuan(phys.int64Value))")
                }
            }

            if content.isBlocked {
                Label("当前校园卡处于挂失或冻结状态，已禁用付款码。", systemImage: "exclamationmark.triangle")
                    .font(.footnote)
                    .foregroundStyle(UjsSemanticColors.dangerTint)
                    .padding(UjsSpacing.md)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(UjsSemanticColors.dangerTint.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
            }

            if content.isLowBalance {
                Label("余额已低于预警阈值（¥ \(cardFormatYuan(content.lowBalanceThresholdFen))），建议及时充值。", systemImage: "bell.badge")
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(UjsSemanticColors.warningTint)
                    .padding(UjsSpacing.md)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(UjsSemanticColors.warningTint.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
            }

            if let rules = content.cardRechargeRules {
                let parts = [
                    rules.minFen.map { "最低 ¥\(cardFormatYuan($0.int64Value))" },
                    rules.maxFen.map { "最高 ¥\(cardFormatYuan($0.int64Value))" },
                    rules.wholeYuanOnly ? "仅限整元" : nil
                ].compactMap { $0 }
                if !parts.isEmpty {
                    Text("充值限额：" + parts.joined(separator: " · "))
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }

            let meta = [
                content.isFromCache ? "本机缓存" : nil,
                content.lastSyncedEpochMillis.map { "更新于 \(cardFormatTimestamp($0.int64Value))" },
                content.inlineNotice?.isEmpty == false ? content.inlineNotice : nil
            ].compactMap { $0 }.joined(separator: " · ")
            if !meta.isEmpty {
                Text(meta)
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
        }
        .padding(UjsSpacing.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    private func subBalanceTile(title: String, amount: String) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text(title)
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .lineLimit(1)
            Text(amount)
                .font(.subheadline.weight(.semibold))
                .monospacedDigit()
                .privacySensitive()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.md)
        .background(UjsSemanticColors.surfaceSecondary, in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
    }

    private var dormSummaryCard: some View {
        let elec = content.electricity
        return Button {
            onFeedback()
            model.onEvent(event: CardUiEventSelectSection(section: .electricity))
            if elec.boundDorm == nil {
                model.onEvent(event: CardUiEventOpenDormPicker.shared)
            }
        } label: {
            HStack(spacing: UjsSpacing.md) {
                Image(systemName: "bolt.fill")
                    .font(.title3)
                    .foregroundStyle(elec.isLowElectricity ? UjsSemanticColors.warningTint : Color.accentColor)
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(elec.boundDorm?.title ?? "宿舍电费")
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                    if let dorm = elec.boundDorm, !dorm.title.isEmpty {
                        if let kwh = elec.remainingKwh {
                            let daysText = elec.estimatedDaysRemaining.map { " · 预计约 \(cardFormatDays($0.doubleValue)) 天" } ?? ""
                            let warn = elec.isLowElectricity ? " · 电量偏低" : ""
                            Text("剩余 \(cardFormatKwh(kwh.doubleValue)) kWh\(daysText)\(warn)")
                                .font(.footnote)
                                .monospacedDigit()
                                .foregroundStyle(elec.isLowElectricity ? UjsSemanticColors.warningTint : .secondary)
                        } else {
                            Text(elec.isLoading ? "正在查询剩余电量…" : "点击查看电费详情")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    } else {
                        Text("点击绑定宿舍，查询剩余电量并开启低电量提醒")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.forward")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            }
            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
            .padding(UjsSpacing.lg)
            .background(
                elec.isLowElectricity ? UjsSemanticColors.warningTint.opacity(0.14) : Color(.systemBackground),
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var recentBillsPreviewCard: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack {
                Text("近期账单")
                    .font(.headline)
                Spacer()
                Button("查看全部") {
                    onFeedback()
                    model.onEvent(event: CardUiEventSelectSection(section: .bills))
                }
                .font(.subheadline)
                .frame(minHeight: UjsTouchTarget.minimum)
            }

            if content.bills.isEmpty {
                Text(content.billsLoading ? "正在同步账单…" : "暂无近期交易记录")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .padding(UjsSpacing.lg)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(content.bills.prefix(5).enumerated()), id: \.offset) { idx, bill in
                        if idx > 0 { Divider().padding(.horizontal, UjsSpacing.lg) }
                        CardBillRow(bill: bill)
                    }
                }
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            }
        }
    }

    @ViewBuilder
    private var billsSection: some View {
        let recentMonths = recentYearMonths(count: 6)

        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: UjsSpacing.sm) {
                ForEach([BillDirectionFilter.all, .expense, .income], id: \.self) { filter in
                    Button {
                        onFeedback()
                        model.onEvent(event: CardUiEventSetBillFilter(filter: filter, month: content.billMonth))
                    } label: {
                        Text(billFilterLabel(filter))
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .tint(content.billFilter == filter ? .accentColor : .secondary)
                    .buttonBorderShape(.capsule)
                }
            }
        }

        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: UjsSpacing.sm) {
                Button {
                    onFeedback()
                    model.onEvent(event: CardUiEventSetBillFilter(filter: content.billFilter, month: nil))
                } label: {
                    Text("全部月份")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .tint(content.billMonth == nil ? .accentColor : .secondary)
                .buttonBorderShape(.capsule)

                ForEach(recentMonths, id: \.self) { month in
                    Button {
                        onFeedback()
                        model.onEvent(event: CardUiEventSetBillFilter(filter: content.billFilter, month: month))
                    } label: {
                        Text(month)
                            .monospacedDigit()
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .tint(content.billMonth == month ? .accentColor : .secondary)
                    .buttonBorderShape(.capsule)
                }
            }
        }

        if content.billsLoading && content.bills.isEmpty {
            UjsLoadingSkeletonView(count: 3)
        } else if let error = content.billsError, content.bills.isEmpty {
            UjsErrorStateView(error: error) {
                model.onEvent(event: CardUiEventSetBillFilter(filter: content.billFilter, month: content.billMonth))
            }
        } else if content.bills.isEmpty {
            UjsEmptyStateView(
                systemImage: "list.bullet.rectangle",
                title: "当前筛选下暂无账单",
                description: "可以切换收支方向或月份条件查看历史记录。",
                actionTitle: "重置筛选"
            ) {
                model.onEvent(event: CardUiEventSetBillFilter(filter: .all, month: nil))
            }
        } else {
            VStack(spacing: 0) {
                ForEach(Array(content.bills.enumerated()), id: \.offset) { idx, bill in
                    if idx > 0 { Divider().padding(.horizontal, UjsSpacing.lg) }
                    CardBillRow(bill: bill)
                }
            }
            .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))

            if let error = content.billsError {
                HStack {
                    Text(domainErrorMessage(error))
                        .font(.footnote)
                        .foregroundStyle(UjsSemanticColors.dangerTint)
                    Spacer()
                    Button {
                        if content.billsPage <= 0 {
                            model.onEvent(event: CardUiEventSetBillFilter(filter: content.billFilter, month: content.billMonth))
                        } else {
                            model.onEvent(event: CardUiEventLoadMoreBills.shared)
                        }
                    } label: {
                        Text("重试")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                }
                .padding(UjsSpacing.md)
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            }

            if content.hasMoreBills {
                Button {
                    onFeedback()
                    model.onEvent(event: CardUiEventLoadMoreBills.shared)
                } label: {
                    Text(content.billsLoading ? "正在加载更多…" : "加载更多账单")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .disabled(content.billsLoading)
            }
        }
    }

    @ViewBuilder
    private var electricitySection: some View {
        let elec = content.electricity
        if let dorm = elec.boundDorm {
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                HStack {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text("已绑定宿舍")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Text(dorm.title)
                            .font(.headline)
                    }
                    Spacer()
                    Button {
                        onOpenElectricityAlert()
                    } label: {
                        Image(systemName: "slider.horizontal.3")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel("低电量提醒设置")
                }

                if elec.isLoading && elec.remainingKwh == nil {
                    UjsLoadingSkeletonView(count: 1)
                } else {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text(elec.remainingKwh.map { "\(cardFormatKwh($0.doubleValue)) kWh" } ?? "—")
                            .font(.largeTitle.bold())
                            .monospacedDigit()
                            .privacySensitive()

                        let meta = [
                            elec.estimatedDaysRemaining.map { "按近期速率预计可用约 \(cardFormatDays($0.doubleValue)) 天" },
                            elec.lastCheckedEpochMillis.map { "更新于 \(cardFormatTimestamp($0.int64Value))" }
                        ].compactMap { $0 }.joined(separator: " · ")
                        if !meta.isEmpty {
                            Text(meta)
                                .font(.footnote)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                if elec.isLowElectricity {
                    Label("当前电量已低于预警阈值（\(cardFormatKwh(elec.lowElectricityThresholdKwh)) kWh），建议尽快购电避免断电。", systemImage: "bolt.trianglebadge.exclamationmark")
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(UjsSemanticColors.warningTint)
                        .padding(UjsSpacing.md)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(UjsSemanticColors.warningTint.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
                }

                if let tip = elec.tip, !tip.isEmpty {
                    Text(tip)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                HStack(spacing: UjsSpacing.md) {
                    if !elec.rechargeBlocked {
                        Button {
                            onFeedback()
                            onOpenRecharge(.electricity)
                        } label: {
                            Label("电费充值", systemImage: "bolt")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                        .disabled(actionsDisabled)
                    }
                    Button {
                        onFeedback()
                        model.onEvent(event: CardUiEventRefreshElectricity.shared)
                    } label: {
                        Text("刷新电量")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                    .disabled(elec.isLoading)
                }

                HStack(spacing: UjsSpacing.lg) {
                    Button("切换宿舍") {
                        onFeedback()
                        model.onEvent(event: CardUiEventOpenDormPicker.shared)
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)
                    Button("解除绑定", role: .destructive) {
                        onFeedback()
                        model.onEvent(event: CardUiEventUnbindDorm.shared)
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
                .font(.subheadline)
            }
            .padding(UjsSpacing.lg)
            .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))

            if let error = elec.error {
                UjsErrorStateView(error: error) {
                    model.onEvent(event: CardUiEventRefreshElectricity.shared)
                }
            }

            if !elec.showDetails.isEmpty {
                VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                    Text("学校电表信息")
                        .font(.headline)
                    ForEach(Array(elec.showDetails.enumerated()), id: \.offset) { _, detail in
                        HStack {
                            Text(detail.label)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                            Spacer()
                            Text(detail.value)
                                .font(.subheadline)
                                .monospacedDigit()
                        }
                    }
                }
                .padding(UjsSpacing.lg)
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            }

            if let rules = elec.rules {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text("购电说明")
                        .font(.headline)
                    let price = (elec.customPrice?.isEmpty == false ? elec.customPrice : nil) ?? rules.price
                    if !price.isEmpty {
                        Text("电价参考：¥\(price) / kWh")
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                    if !rules.remark.isEmpty {
                        Text(rules.remark)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(UjsSpacing.lg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            }
        } else {
            UjsEmptyStateView(
                systemImage: "bolt.slash",
                title: "尚未绑定宿舍",
                description: "选择校区、区域、楼栋与房间后即可实时查询剩余电量、估算可用天数并开启低电量提醒。",
                actionTitle: "选择并绑定宿舍"
            ) {
                onFeedback()
                model.onEvent(event: CardUiEventOpenDormPicker.shared)
            }
        }
    }

    private func billFilterLabel(_ filter: BillDirectionFilter) -> String {
        switch filter {
        case .all: "全部"
        case .expense: "支出"
        case .income: "收入"
        }
    }

    private func recentYearMonths(count: Int) -> [String] {
        let cal = Calendar(identifier: .gregorian)
        let now = Date()
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM"
        formatter.timeZone = TimeZone(identifier: "Asia/Shanghai")
        return (0..<count).compactMap { offset in
            cal.date(byAdding: .month, value: -offset, to: now).map { formatter.string(from: $0) }
        }
    }
}

private struct CardBillRow: View {
    let bill: CardBill

    var body: some View {
        HStack(spacing: UjsSpacing.md) {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text(bill.title.isEmpty ? "校园卡交易" : bill.title)
                    .font(.body)
                    .lineLimit(1)
                let meta = [bill.time, bill.payment.isEmpty ? bill.category : bill.payment]
                    .filter { !$0.isEmpty }
                    .joined(separator: " · ")
                if !meta.isEmpty {
                    Text(meta)
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 0)
            VStack(alignment: .trailing, spacing: UjsSpacing.xs) {
                Text(formattedAmount)
                    .font(.headline)
                    .monospacedDigit()
                    .foregroundStyle(bill.direction == .income ? UjsSemanticColors.successTint : .primary)
                    .privacySensitive()
                if let bal = bill.balanceFen {
                    Text("余额 ¥\(cardFormatYuan(bal.int64Value))")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .privacySensitive()
                }
            }
        }
        .padding(.horizontal, UjsSpacing.lg)
        .padding(.vertical, UjsSpacing.md)
    }

    private var formattedAmount: String {
        guard let fen = bill.amountFen else { return "—" }
        let prefix: String = switch bill.direction {
        case .income: "+"
        case .expense: "−"
        case .all: ""
        }
        return "\(prefix)¥\(cardFormatYuan(abs(fen.int64Value)))"
    }
}

private struct CardPaymentCodeSheet: View {
    let paymentCode: PaymentCodeUiState
    let onSelectMethod: (String) -> Void
    let onRefresh: () -> Void
    let onDismiss: () -> Void

    private var readyState: PaymentCodeUiStateReady? {
        if case .ready(let value) = onEnum(of: paymentCode) { return value }
        return nil
    }

    var body: some View {
        UjsDynamicCodeSheet(
            title: "校园卡付款码",
            state: mappedState,
            securityHint: "付款码仅限本人实时消费使用，不缓存、不记录日志；切到后台将立即隐藏并失效。",
            onRefresh: onRefresh,
            onDismiss: onDismiss
        ) {
            if let ready = readyState, ready.methods.count > 1 {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: UjsSpacing.sm) {
                        ForEach(ready.methods, id: \.id) { method in
                            Button {
                                onSelectMethod(method.id)
                            } label: {
                                Text(method.name)
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .tint(method.id == ready.selectedMethodId ? .accentColor : .secondary)
                            .buttonBorderShape(.capsule)
                        }
                    }
                }
            }
        }
    }

    private var mappedState: UjsDynamicCodeDisplayState {
        switch onEnum(of: paymentCode) {
        case .hidden:
            return .hidden
        case .loading:
            return .loading(message: "正在获取实时付款码…")
        case .ready(let value):
            return .ready(
                codeValue: value.codeValue,
                subtitle: value.methodName,
                remainingSeconds: Int(value.remainingSeconds),
                totalSeconds: Int(value.totalSeconds)
            )
        case .expired(let value):
            return .expired(reason: value.reason)
        case .error(let value):
            return .error(value.error)
        }
    }
}

private struct CardDormPickerSheet: View {
    let picker: DormPickerUiState
    let onSelectOption: (String) -> Void
    let onPreviousLevel: () -> Void
    let onDismiss: () -> Void

    private let stepTitles = ["选择校区", "选择区域", "选择楼栋", "选择房间"]

    var body: some View {
        NavigationStack {
            Group {
                if picker.isLoading {
                    UjsLoadingSkeletonView(count: 3)
                } else if let err = picker.error {
                    UjsErrorStateView(error: err, retryLabel: picker.level > 0 ? "返回上一级" : "关闭") {
                        if picker.level > 0 { onPreviousLevel() } else { onDismiss() }
                    }
                } else if picker.options.isEmpty {
                    UjsEmptyStateView(
                        systemImage: "bolt.slash",
                        title: "暂无可选宿舍",
                        description: "当前层级未返回宿舍列表，请返回上一级重新选择。",
                        actionTitle: picker.level > 0 ? "返回上一级" : nil,
                        onAction: picker.level > 0 ? onPreviousLevel : nil
                    )
                } else {
                    List {
                        if !picker.selected.isEmpty {
                            Section {
                                Text(picker.selected.map(\.name).joined(separator: " · "))
                                    .font(.footnote)
                                    .foregroundStyle(.tint)
                            }
                        }
                        Section {
                            ForEach(picker.options, id: \.id) { option in
                                Button {
                                    onSelectOption(option.id)
                                } label: {
                                    HStack {
                                        Text(option.name)
                                            .foregroundStyle(.primary)
                                        Spacer()
                                        Image(systemName: "chevron.forward")
                                            .font(.caption)
                                            .foregroundStyle(.tertiary)
                                    }
                                    .frame(minHeight: UjsTouchTarget.minimum)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle(stepTitles.indices.contains(Int(picker.level)) ? stepTitles[Int(picker.level)] : "选择宿舍")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if picker.level > 0 {
                    ToolbarItem(placement: .topBarLeading) {
                        Button("上一级") { onPreviousLevel() }
                    }
                }
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { onDismiss() }
                }
            }
        }
    }
}

private struct CardBalanceAlertSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var enabled: Bool
    @State private var thresholdText: String
    let originalFen: Int64
    let onSave: (Bool, Int64) -> Void

    init(enabled: Bool, thresholdFen: Int64, onSave: @escaping (Bool, Int64) -> Void) {
        _enabled = State(initialValue: enabled)
        _thresholdText = State(initialValue: cardFormatYuan(thresholdFen))
        self.originalFen = thresholdFen
        self.onSave = onSave
    }

    private var parsedFen: Int64? {
        guard let value = Double(thresholdText.trimmingCharacters(in: .whitespaces)),
              value > 0, value <= 10000 else { return nil }
        return Int64((value * 100.0).rounded())
    }

    var body: some View {
        NavigationStack {
            Form {
                Toggle("开启低余额提醒", isOn: $enabled)
                TextField("提醒阈值（元）", text: $thresholdText)
                    .keyboardType(.decimalPad)
                    .disabled(!enabled)
            }
            .navigationTitle("低余额提醒")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onSave(enabled, parsedFen ?? originalFen)
                    }
                    .disabled(enabled && parsedFen == nil)
                }
            }
        }
    }
}

private struct CardElectricityAlertSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var enabled: Bool
    @State private var thresholdText: String
    let originalKwh: Double
    let onSave: (Bool, Double) -> Void

    init(enabled: Bool, thresholdKwh: Double, onSave: @escaping (Bool, Double) -> Void) {
        _enabled = State(initialValue: enabled)
        _thresholdText = State(initialValue: cardFormatKwh(thresholdKwh))
        self.originalKwh = thresholdKwh
        self.onSave = onSave
    }

    private var parsedKwh: Double? {
        guard let value = Double(thresholdText.trimmingCharacters(in: .whitespaces)),
              value > 0, value <= 5000 else { return nil }
        return value
    }

    var body: some View {
        NavigationStack {
            Form {
                Toggle("开启低电量提醒", isOn: $enabled)
                TextField("提醒阈值（kWh）", text: $thresholdText)
                    .keyboardType(.decimalPad)
                    .disabled(!enabled)
            }
            .navigationTitle("低电量提醒")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onSave(enabled, parsedKwh ?? originalKwh)
                    }
                    .disabled(enabled && parsedKwh == nil)
                }
            }
        }
    }
}

func cardFormatYuan(_ fen: Int64) -> String {
    let negative = fen < 0
    let absFen = fen == Int64.min ? UInt64(Int64.max) + 1 : UInt64(abs(fen))
    let yuan = absFen / 100
    let cents = absFen % 100
    let formatted = String(format: "%llu.%02llu", yuan, cents)
    return negative ? "-\(formatted)" : formatted
}

func cardFormatKwh(_ kwh: Double) -> String {
    let rounded = (kwh * 10.0).rounded() / 10.0
    if rounded == Double(Int64(rounded)) {
        return "\(Int64(rounded))"
    }
    return String(format: "%.1f", rounded)
}

private func cardFormatDays(_ days: Double) -> String {
    let rounded = (days * 10.0).rounded() / 10.0
    if rounded >= 10 || rounded == Double(Int64(rounded)) {
        return "\(Int64(rounded.rounded()))"
    }
    return String(format: "%.1f", rounded)
}

private func cardFormatTimestamp(_ epochMillis: Int64) -> String {
    let date = Date(timeIntervalSince1970: TimeInterval(epochMillis) / 1000.0)
    let formatter = DateFormatter()
    formatter.dateFormat = "MM-dd HH:mm"
    formatter.timeZone = TimeZone(identifier: "Asia/Shanghai")
    return formatter.string(from: date)
}
