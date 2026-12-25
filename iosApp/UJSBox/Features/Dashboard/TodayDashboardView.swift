import SwiftUI
@preconcurrency import UJSBoxShared

struct TodayDashboardView: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    @Environment(\.dynamicTypeSize) private var typeSize
    let hub: CampusHubState?
    let onLogin: () -> Void
    @State private var isEditing: Bool

    init(hub: CampusHubState?, onLogin: @escaping () -> Void, initialEditing: Bool = false) {
        self.hub = hub
        self.onLogin = onLogin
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
                    Menu {
                        Button("扫码绑定饮水机", systemImage: "drop") { scan(.water) }
                        Button("扫码添加洗衣机", systemImage: "washer") { scan(.laundry) }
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
                    if hub.shortcuts.contains(where: \.web) { PortalStatusView() }
                    if dashboard.offline {
                        Label("当前离线，仅显示本机缓存。下拉可重新连接。", systemImage: "wifi.slash")
                            .font(.subheadline).foregroundStyle(.secondary)
                    } else if !dashboard.connected || dashboard.authConflict != nil {
                        signInCard
                    }
                    let cards = hub.cards.filter { $0.visible && (dashboard.hasCampusAccess || !$0.requiresCampusAccess) }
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
    }

    private func scan(_ route: UjsSession.ServiceRoute) {
        session.requestedScanner = route
        session.paths[.today] = [route]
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

    private var identity: some View {
        Button(action: onLogin) {
            Label(dashboard.offline ? "离线模式" : (dashboard.connected ? "校内已连接" : "校内未连接"),
                  systemImage: dashboard.connected ? "checkmark.circle.fill" : "person.crop.circle")
                .font(.subheadline)
                .foregroundStyle(dashboard.connected ? UjsSemanticColors.successTint : .secondary)
                .frame(minHeight: UjsTouchTarget.minimum)
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder private var signInCard: some View {
        if let conflict = dashboard.authConflict {
            CampusConnectionIssue(conflict: conflict)
        } else {
            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                Label("江苏大学统一身份认证", systemImage: "person.crop.circle")
                    .font(.headline)
                Text("登录后同步课表、志愿时长与校园邮件。生活设备和公交可独立使用。")
                    .font(.subheadline).foregroundStyle(.secondary)
                Button(action: onLogin) {
                    Text("登录校内账号").frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
            }
            .dashboardCard()
        }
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

struct CampusConnectionIssue: View {
    @Environment(UjsSession.self) private var session
    let conflict: DomainErrorVpnConflict

    var body: some View {
        UjsVpnConflictStateView(error: conflict, onRetry: {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRetryAfterVpnConflict.shared)
        }, onIgnoreAndContinue: {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventIgnoreVpnConflictAndRetry.shared)
        })
    }
}
