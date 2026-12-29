import SwiftUI
@preconcurrency import UJSBoxShared

struct TodayDashboardView: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    @Environment(\.dynamicTypeSize) private var typeSize
    let hub: CampusHubState?
    let uxPrefs: AppUxPreferencesState
    let hasLocalCampusScope: Bool
    let onLogin: () -> Void
    let onTriggerAutoLogin: (() -> Void)?
    @State private var isEditing: Bool
    @State private var showGuideSheet = false
    @State private var pendingLoginAfterGuide = false

    init(
        hub: CampusHubState?,
        uxPrefs: AppUxPreferencesState = AppUxPreferencesState(
            onboardingDismissed: false,
            appearanceMode: .system,
            dndEnabled: false,
            dndStartHour: 23,
            dndEndHour: 7,
            preferenceError: false
        ),
        hasLocalCampusScope: Bool = false,
        onLogin: @escaping () -> Void,
        onTriggerAutoLogin: (() -> Void)? = nil,
        initialEditing: Bool = false
    ) {
        self.hub = hub
        self.uxPrefs = uxPrefs
        self.hasLocalCampusScope = hasLocalCampusScope
        self.onLogin = onLogin
        self.onTriggerAutoLogin = onTriggerAutoLogin
        _isEditing = State(initialValue: initialEditing)
    }

    var body: some View {
        Group {
            if isEditing, let hub {
                editModeContent(hub)
            } else {
                normalContent
            }
        }
        .toolbar {
            if isEditing {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { isEditing = false }
                }
            } else {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if hub != nil {
                        Button {
                            isEditing = true
                        } label: {
                            Label("自定义今日页", systemImage: "slider.horizontal.3")
                        }
                    }
                    Button {
                        session.openUnifiedScanner()
                    } label: {
                        Label("扫一扫", systemImage: "qrcode.viewfinder")
                    }
                }
            }
        }
    }

    private func editModeContent(_ hub: CampusHubState) -> some View {
        let hasActiveDevices = dashboard.waterActivity != nil || !dashboard.laundryActivities.isEmpty
        return VStack(spacing: 0) {
            // Active water/laundry and unsettled orders remain pinned above the editor.
            if hasActiveDevices {
                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    DashboardDeviceCards()
                }
                .padding(.horizontal, UjsSpacing.lg)
                .padding(.vertical, UjsSpacing.md)
                .background(UjsSemanticColors.surfaceGrouped)
            }
            DashboardEditorView(
                hub: hub,
                hasPinnedDeviceActivity: hasActiveDevices,
                onAddShortcut: { session.campusHubViewModel.addShortcut(key: $0) },
                onRemoveShortcut: { session.campusHubViewModel.removeShortcut(key: $0) },
                onReorderShortcuts: { session.campusHubViewModel.reorderShortcuts(orderedKeys: $0) },
                onToggleCard: { session.campusHubViewModel.toggleCard(key: $0) },
                onReorderCards: { session.campusHubViewModel.reorderCards(orderedKeys: $0) },
                onSetCardDensity: { key, density in
                    session.campusHubViewModel.setCardDensity(key: key, density: density)
                },
                onReset: { session.campusHubViewModel.resetDashboardPreferences() }
            )
        }
        .background(UjsSemanticColors.surfaceGrouped)
    }

    private var normalContent: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                header
                DashboardDeviceCards()
                if let hub {
                    if !hub.shortcuts.isEmpty {
                        ServiceShortcuts(services: hub.shortcuts, pinned: hub.pinned)
                            .padding(.vertical, UjsSpacing.xs)
                    }
                    if hub.preferenceError {
                        Label("快捷栏偏好暂时无法保存，请稍后重试。", systemImage: "exclamationmark.triangle")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                    if hub.shortcuts.contains(where: \.web) { PortalStatusView(onLogin: onLogin) }
                    if dashboard.offline {
                        Button {
                            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
                        } label: {
                            HStack(spacing: UjsSpacing.sm) {
                                Image(systemName: "wifi.slash")
                                    .foregroundStyle(UjsSemanticColors.warningTint)
                                Text("当前离线 · 展示本机缓存数据")
                                    .font(.subheadline)
                                    .foregroundStyle(.primary)
                                Spacer(minLength: 0)
                                Text("重新连接")
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.tint)
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .dashboardCard()
                        }
                        .buttonStyle(.plain)
                    } else if !dashboard.connected || dashboard.authConflict != nil {
                        signInCard
                    }
                    let cards = hub.cards.filter { item in
                        item.visible && (
                            dashboard.hasCampusAccess ||
                                !item.requiresCampusAccess ||
                                (item.key == "academic" && hasLocalCampusScope)
                        )
                    }
                    ForEach(rows(cards), id: \.id) { row in
                        if let second = row.second {
                            HStack(alignment: .top, spacing: UjsSpacing.md) {
                                editableCard(row.first)
                                editableCard(second)
                            }
                        } else {
                            editableCard(row.first)
                        }
                    }
                    if cards.isEmpty {
                        UjsEmptyStateView(
                            systemImage: "slider.horizontal.3",
                            title: "今日卡片已隐藏",
                            description: "可在此重新开启卡片或调整顺序。",
                            actionTitle: "自定义今日页"
                        ) {
                            isEditing = true
                        }
                    }
                } else {
                    UjsLoadingSkeletonView()
                }
            }
            .padding(UjsSpacing.lg)
        }
        .background(UjsSemanticColors.surfaceGrouped)
        .refreshable { await refreshDashboard() }
        .sheet(isPresented: $showGuideSheet, onDismiss: {
            if pendingLoginAfterGuide {
                pendingLoginAfterGuide = false
                onLogin()
            }
        }) {
            OnboardingGuideSheetView(
                campusStatus: dashboard.connected ? "已连接" : (dashboard.offline ? "离线缓存" : "未登录"),
                campusSignedIn: dashboard.connected,
                waterStatus: guideWaterStatus,
                laundryStatus: guideLaundryStatus,
                parcelStatus: guideParcelStatus,
                onLoginCampus: { pendingLoginAfterGuide = true },
                onOpenRoute: { route in session.paths[.today] = [route] },
                onSkip: { session.appUxPreferencesViewModel.dismissOnboarding() }
            )
        }
    }

    private var header: some View {
        ViewThatFits(in: .horizontal) {
            HStack { dateLabel; Spacer(); identity }
            VStack(alignment: .leading, spacing: UjsSpacing.xs) { dateLabel; identity }
        }
    }

    private var dateLabel: some View {
        TimelineView(.everyMinute) { context in
            Text(context.date, format: .dateTime.month().day().weekday(.wide))
                .font(.headline).monospacedDigit().fixedSize(horizontal: true, vertical: false)
        }
    }

    @ViewBuilder private var identity: some View {
        if dashboard.connected && dashboard.autoLogin.hasLoggedInBefore {
            EmptyView()
        } else {
            Button(action: onLogin) {
                let labelText: String = {
                    if dashboard.offline { return "离线模式" }
                    if dashboard.connected { return "校内已连接" }
                    if dashboard.autoLogin.isAutoLoggingIn { return "自动重连中…" }
                    if dashboard.autoLogin.sessionKickedOut { return "会话已下线" }
                    if dashboard.autoLogin.hasLoggedInBefore { return "当前线路未连接" }
                    return "校内未连接"
                }()
                let symbol: String = {
                    if dashboard.connected { return "checkmark.circle.fill" }
                    if dashboard.autoLogin.isAutoLoggingIn { return "arrow.triangle.2.circlepath" }
                    if dashboard.autoLogin.sessionKickedOut { return "exclamationmark.triangle" }
                    return "person.crop.circle"
                }()
                Label(labelText, systemImage: symbol)
                    .font(.subheadline)
                    .foregroundStyle(
                        dashboard.connected
                            ? UjsSemanticColors.successTint
                            : (dashboard.autoLogin.sessionKickedOut ? UjsSemanticColors.warningTint : .secondary)
                    )
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.plain)
        }
    }

    @ViewBuilder private var signInCard: some View {
        if let conflict = dashboard.authConflict {
            CampusConnectionIssue(conflict: conflict)
        } else if dashboard.autoLogin.hasLoggedInBefore {
            TodayCampusSessionRecoveryCardView(
                autoLogin: dashboard.autoLogin,
                signedOutNotice: CampusAutoLoginPresentation.signedOutNotice(from: dashboard.authState),
                onTriggerAutoLogin: {
                    if let onTriggerAutoLogin {
                        onTriggerAutoLogin()
                    } else {
                        session.campusAuthViewModel.onEvent(event: CampusAuthUiEventTriggerAutoLogin.shared)
                    }
                },
                onLogin: onLogin
            )
        } else if !uxPrefs.onboardingDismissed {
            TodayFirstRunCardView(
                onLogin: onLogin,
                onOpenGuide: { showGuideSheet = true },
                onSkip: { session.appUxPreferencesViewModel.dismissOnboarding() },
                onOpenScan: { session.openUnifiedScanner() },
                onOpenRoute: { route in session.paths[.today] = [route] }
            )
        } else {
            TodaySignedOutCardView(
                onLogin: onLogin,
                onOpenGuide: { showGuideSheet = true },
                onOpenScan: { session.openUnifiedScanner() },
                onOpenRoute: { route in session.paths[.today] = [route] }
            )
        }
    }

    private var guideWaterStatus: String {
        guard let account = dashboard.waterAccount else { return "未登录" }
        switch onEnum(of: account) {
        case .signedIn: return "已登录"
        case .smsCodeSent: return "待验证"
        case .error: return "需检查"
        case .signedOut: return "未登录"
        }
    }

    private var guideLaundryStatus: String {
        guard let account = dashboard.laundryAccount else { return "未登录" }
        switch onEnum(of: account) {
        case .signedIn: return "已登录"
        case .codeSent: return "待验证"
        case .error: return "需检查"
        case .signedOut: return "未登录"
        }
    }

    private var guideParcelStatus: String {
        if let parcel = dashboard.parcel {
            if parcel.pendingCount > 0 { return "\(parcel.pendingCount) 件待取" }
            if parcel.inTransitCount > 0 { return "\(parcel.inTransitCount) 件在途" }
        }
        return "独立授权"
    }

    private struct Row: Identifiable {
        let first: DashboardCard
        var second: DashboardCard? = nil
        var id: String { first.key }
    }

    // Only adjacent metrics can share a row. Never move a card across a user-ordered slot.
    private func rows(_ cards: [DashboardCard]) -> [Row] {
        var result: [Row] = []
        let metrics = ["volunteer", "mail"]
        for item in cards {
            if !typeSize.isAccessibilitySize, metrics.contains(item.key),
               let last = result.last, last.second == nil, metrics.contains(last.first.key) {
                result[result.count - 1].second = item
            } else {
                result.append(Row(first: item))
            }
        }
        return result
    }

    @ViewBuilder private func editableCard(_ item: DashboardCard) -> some View {
        card(item)
            .contextMenu {
                Button("自定义今日页", systemImage: "slider.horizontal.3") {
                    isEditing = true
                }
                if item.supportsDensity {
                    let targetLabel = item.density == .compact ? item.detailedLabel : item.compactLabel
                    Button("切换为\(targetLabel)", systemImage: "rectangle.compress.vertical") {
                        session.campusHubViewModel.toggleCardDensity(key: item.key)
                    }
                }
                Button("隐藏此卡片", systemImage: "eye.slash", role: .destructive) {
                    session.campusHubViewModel.toggleCard(key: item.key)
                }
            }
    }

    @ViewBuilder private func card(_ card: DashboardCard) -> some View {
        switch card.key {
        case "academic": DashboardCourseCard(density: card.density, onLogin: onLogin)
        case "study": DashboardStudyCard(density: card.density, onLogin: onLogin)
        case "card": DashboardCardOverview(density: card.density, onLogin: onLogin)
        case "volunteer": DashboardMetricCard(route: .volunteer, title: card.title, density: card.density, onLogin: onLogin)
        case "mail": DashboardMetricCard(route: .mail, title: card.title, density: card.density, onLogin: onLogin)
        case "bus": DashboardBusCard()
        case "bath": DashboardBathCard()
        case "parcel": DashboardParcelCard()
        default: EmptyView()
        }
    }

    private func refreshDashboard() async {
        // Each intent starts work in its own KMP viewModelScope. Never send water transaction events here.
        if dashboard.connected {
            session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared)
            if hub?.cards.contains(where: { $0.key == "study" && $0.visible }) == true {
                session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventRefresh.shared)
            }
            session.cardViewModel.onEvent(event: CardUiEventRefresh.shared)
        }
        if let account = dashboard.laundryAccount, case .signedIn = onEnum(of: account) {
            session.pangguaiViewModel.onEvent(event: PangguaiUiEventRefresh.shared)
        }
        if let account = dashboard.waterAccount, case .signedIn = onEnum(of: account),
           let water = dashboard.water, case .idle = onEnum(of: water) {
            session.quzhiViewModel.onEvent(event: WaterSessionUiEventRefreshAccount.shared)
        }
        if hub?.cards.contains(where: { $0.key == "bus" && $0.visible }) == true {
            session.busViewModel.onEvent(event: BusUiEventRefresh.shared)
        }
        if hub?.cards.contains(where: { $0.key == "bath" && $0.visible }) == true && dashboard.bath?.isMaintenance != true {
            session.bathViewModel.onEvent(event: BathUiEventRefresh.shared)
        }
        session.parcelViewModel.onEvent(event: ParcelUiEventRefresh.shared)
        await dashboard.refreshCampusBadges(using: session)
    }
}

extension View {
    func dashboardCard() -> some View {
        frame(maxWidth: .infinity, alignment: .leading)
            .padding(UjsSpacing.lg)
            .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}
