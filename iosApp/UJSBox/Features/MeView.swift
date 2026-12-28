import SwiftUI
@preconcurrency import UJSBoxShared

struct MeView: View {
    private enum ActiveSheet: Identifiable {
        case editingCards
        case appearance
        case notifications
        case dataCache
        case about
        case guide

        var id: Self { self }
    }

    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    @Environment(\.dynamicTypeSize) private var typeSize
    let hub: CampusHubState?
    let uxPrefs: AppUxPreferencesState
    @Binding var autoSyncCourse: Bool
    let onLogin: () -> Void
    let onDiagnostics: (() -> Void)?
    @State private var activeSheet: ActiveSheet?
    @State private var pendingSheet: ActiveSheet?
    @State private var pendingLoginAfterSheet = false
    @State private var editingGoal = false
    @State private var hours = ""

    var body: some View {
        List {
            Section {
                identity
                if let conflict = dashboard.authConflict {
                    CampusConnectionIssue(conflict: conflict)
                }
                if dashboard.hasCampusAccess {
                    assets
                    if let address = dashboard.mail?.accountAddress, !address.isEmpty {
                        LabeledContent("校园邮箱", value: address).privacySensitive()
                    }
                }
            }
            Section("账号中心") {
                account(.card, name: "校园一卡通", symbol: "creditcard", status: cardStatus, alert: cardNeedsAttention)
                account(.water, name: "趣智饮水", symbol: "drop", status: waterStatus, alert: waterNeedsAttention)
                account(.bath, name: "洗浴热水", symbol: "shower", status: bathStatus, alert: false)
                account(.laundry, name: "胖乖洗衣", symbol: "washer", status: laundryStatus, alert: laundryNeedsAttention)
                account(.parcel, name: "驿站取件", symbol: "shippingbox", status: parcelStatus, alert: false)
            }
            Section("个性化") {
                Button { activeSheet = .editingCards } label: {
                    Label("今日首页自定义", systemImage: "rectangle.grid.1x2")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .disabled(hub == nil)
                goal
                Toggle(isOn: $autoSyncCourse) {
                    Label("今日课程灵动岛自动同步", systemImage: "calendar.badge.clock")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
            }
            Section("设置") {
                Button { activeSheet = .appearance } label: {
                    LabeledContent {
                        Text(uxPrefs.appearanceMode.displayLabel).font(.subheadline).foregroundStyle(.secondary)
                    } label: {
                        Label("外观主题", systemImage: "circle.lefthalf.filled")
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)

                Button { activeSheet = .notifications } label: {
                    LabeledContent {
                        Text(notificationSummary).font(.subheadline).monospacedDigit().foregroundStyle(.secondary)
                    } label: {
                        Label("通知与提醒", systemImage: "bell")
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)

                Button { activeSheet = .dataCache } label: {
                    Label("数据与缓存", systemImage: "internaldrive")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)

                Button { activeSheet = .guide } label: {
                    Label("新手引导与账号说明", systemImage: "graduationcap")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)

                Button { activeSheet = .about } label: {
                    Label("关于 UJS Box", systemImage: "info.circle")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)
            }
            Section("支持与反馈") {
                NavigationLink(value: UjsSession.ServiceRoute.feedback) {
                    LabeledContent {
                        if !feedbackStatus.isEmpty {
                            Text(feedbackStatus).font(.subheadline).monospacedDigit()
                        }
                    } label: {
                        Label("意见反馈", systemImage: "square.and.pencil")
                    }
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
            }
            if let onDiagnostics {
                Section("系统与诊断") {
                    Button(action: onDiagnostics) {
                        #if DEBUG
                        Label("开发者模式与运行日志", systemImage: "slider.horizontal.3")
                            .frame(minHeight: UjsTouchTarget.minimum)
                        #else
                        Label("运行诊断", systemImage: "stethoscope")
                            .frame(minHeight: UjsTouchTarget.minimum)
                        #endif
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .refreshable { await dashboard.refreshCampusBadges(using: session) }
        .sheet(item: $activeSheet, onDismiss: {
            if pendingLoginAfterSheet {
                pendingLoginAfterSheet = false
                onLogin()
            } else if let next = pendingSheet {
                pendingSheet = nil
                activeSheet = next
            }
        }) { sheet in
            switch sheet {
            case .editingCards:
                if let hub { DashboardEditorSheetView(hub: hub) }
            case .appearance:
                SettingsAppearanceSheetView(currentMode: uxPrefs.appearanceMode)
            case .notifications:
                SettingsNotificationCenterSheetView(uxPrefs: uxPrefs)
            case .dataCache:
                SettingsDataAndCacheSheetView(
                    onClearCaches: { session.container.clearNonEssentialCaches() },
                    onResetDashboard: { session.campusHubViewModel.resetDashboardPreferences() },
                    onReopenOnboarding: {
                        session.appUxPreferencesViewModel.resetOnboarding()
                        pendingSheet = .guide
                    }
                )
            case .about:
                SettingsAboutSheetView(onOpenGuide: { pendingSheet = .guide })
            case .guide:
                OnboardingGuideSheetView(
                    campusStatus: dashboard.connected ? "已连接" : (dashboard.offline ? "离线缓存" : "未登录"),
                    campusSignedIn: dashboard.connected,
                    waterStatus: waterStatus,
                    laundryStatus: laundryStatus,
                    parcelStatus: parcelStatus,
                    onLoginCampus: { pendingLoginAfterSheet = true },
                    onOpenRoute: { route in session.paths[.me] = [route] },
                    onSkip: { session.appUxPreferencesViewModel.dismissOnboarding() }
                )
            }
        }
        .alert("志愿目标时长", isPresented: $editingGoal) {
            TextField("小时", text: $hours).keyboardType(.decimalPad)
            Button("取消", role: .cancel) { hours = "" }
            Button("保存") {
                guard dashboard.connected else { return }
                session.volunteerViewModel.updateGoal(hours: hours.replacingOccurrences(of: ",", with: "."))
                hours = ""
            }
            .disabled(hours.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        } message: {
            Text("请输入大于零的小时数，例如 40 或 60.5。")
        }
        .onChange(of: dashboard.activeScope) { _, _ in
            editingGoal = false
            hours = ""
        }
    }

    private var identity: some View {
        Button(action: onLogin) {
            HStack(spacing: UjsSpacing.md) {
                Image(systemName: dashboard.connected ? "person.crop.circle.badge.checkmark" : "person.crop.circle")
                    .font(.largeTitle).foregroundStyle(.tint)
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text("江苏大学统一身份认证").font(.headline)
                    Text("\(dashboard.offline ? "离线模式" : dashboard.accountLabel) · \(dashboard.networkLabel)")
                        .font(.subheadline).monospacedDigit().foregroundStyle(.secondary).privacySensitive()
                    Text(dashboard.offline ? "仅显示缓存，下拉重试连接" : (dashboard.connected ? "管理登录与网络通道" : "登录后查看个人校园数据"))
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.forward").font(.caption).foregroundStyle(.secondary)
            }
            .frame(minHeight: UjsTouchTarget.minimum)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var assets: some View {
        let columns = typeSize.isAccessibilitySize ? 1 : 3
        let summary = dashboard.volunteer?.summary
        let grades = dashboard.grades
        return LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: columns), spacing: UjsSpacing.md) {
            Button { session.paths[.me] = [.volunteer] } label: {
                asset("志愿（小时）", value: summary?.totalHours, cached: summary?.fromCache == true,
                      loading: dashboard.volunteerLoad.busy, failed: dashboard.volunteerLoad.error != nil)
            }
            Button {
                session.open(.academic)
                session.academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: .grades))
            } label: {
                asset("GPA", value: grades?.autoSummary.allCourses.gpa.map { formatGradesGpa($0.doubleValue) },
                      cached: grades?.isOfflineCached == true, loading: grades?.isLoading == true,
                      failed: grades?.error != nil || grades?.vpnConflict != nil)
            }
            .accessibilityHint(grades?.selectedScopeLabel ?? "查看成绩")
            Button { session.paths[.me] = [.mail] } label: {
                asset("未读邮件", value: dashboard.mail.map { String($0.totalUnread) },
                      cached: dashboard.mail?.fromCache == true, loading: dashboard.mailLoad.busy,
                      failed: dashboard.mailLoad.error != nil)
            }
        }
        .buttonStyle(.borderless)
        .privacySensitive()
    }

    private func asset(_ title: String, value: String?, cached: Bool, loading: Bool, failed: Bool) -> some View {
        VStack(spacing: UjsSpacing.xs) {
            Text(value ?? (loading ? "…" : "—"))
                .font(.title3.bold()).monospacedDigit().foregroundStyle(.primary)
            Text(title).font(.caption).foregroundStyle(.secondary)
            if cached || failed {
                Text(cached ? "离线缓存" : "更新失败").font(.caption2).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
        .contentShape(Rectangle())
    }

    @ViewBuilder private var goal: some View {
        if dashboard.connected {
            if let summary = dashboard.volunteer?.summary {
                Button {
                    hours = summary.goalHours
                    editingGoal = true
                } label: {
                    LabeledContent("志愿目标时长", value: "\(summary.goalHours) 小时")
                        .monospacedDigit().frame(minHeight: UjsTouchTarget.minimum)
                }
            } else {
                NavigationLink(value: UjsSession.ServiceRoute.volunteer) {
                    Text("志愿目标时长").frame(minHeight: UjsTouchTarget.minimum)
                }
            }
            if let error = dashboard.volunteerLoad.error {
                DashboardIssue(error: error, onLogin: onLogin) { ignore in
                    session.volunteerViewModel.refresh(ignore: ignore)
                }
            }
        } else {
            Button(action: onLogin) {
                Text(dashboard.offline ? "恢复连接后可调整志愿目标" : "登录后设置志愿目标时长").frame(minHeight: UjsTouchTarget.minimum)
            }
        }
    }

    private func account(
        _ route: UjsSession.ServiceRoute,
        name: String,
        symbol: String,
        status: String,
        alert: Bool = false
    ) -> some View {
        NavigationLink(value: route) {
            LabeledContent {
                Text(status)
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(alert ? UjsSemanticColors.dangerTint : .secondary)
            } label: {
                Label(name, systemImage: symbol)
            }
            .frame(minHeight: UjsTouchTarget.minimum)
        }
    }

    private var notificationSummary: String {
        if uxPrefs.dndEnabled {
            return String(format: "免打扰 %02d:00–%02d:00", Int(uxPrefs.dndStartHour), Int(uxPrefs.dndEndHour))
        }
        return "提醒矩阵"
    }

    private var cardNeedsAttention: Bool {
        guard let state = dashboard.cardState else { return false }
        switch onEnum(of: state) {
        case .cardAuthRequired, .error, .vpnConflict: return true
        default: return false
        }
    }

    private var cardStatus: String {
        if !dashboard.hasCampusAccess { return "需先登录校内账号" }
        if let state = dashboard.cardState {
            switch onEnum(of: state) {
            case .cardAuthRequired: return "待授权 · 一键重连"
            case .error: return "异常 · 去重试"
            case .vpnConflict: return "网络冲突 · 去排查"
            default: break
            }
        }
        if let badge = dashboard.badge(for: "card") { return "已连接 · \(badge)" }
        return "点击查看状态"
    }

    private var bathStatus: String {
        if let badge = dashboard.badge(for: "bath") { return badge }
        return "未登录"
    }

    private var parcelStatus: String {
        if let badge = dashboard.badge(for: "parcel") { return badge }
        return "独立授权"
    }

    private var waterNeedsAttention: Bool {
        guard let account = dashboard.waterAccount else { return false }
        if case .error = onEnum(of: account) { return true }
        return false
    }

    private var laundryNeedsAttention: Bool {
        guard let account = dashboard.laundryAccount else { return false }
        if case .error = onEnum(of: account) { return true }
        return false
    }

    private var waterStatus: String {
        if let badge = dashboard.badge(for: "water") { return badge }
        guard let account = dashboard.waterAccount else { return "正在读取" }
        switch onEnum(of: account) {
        case .signedIn: return "已登录"
        case .signedOut: return "未登录"
        case .smsCodeSent: return "待验证"
        case .error: return "账号异常 · 去检查"
        }
    }

    private var laundryStatus: String {
        if let badge = dashboard.badge(for: "laundry") { return badge }
        guard let account = dashboard.laundryAccount else { return "正在读取" }
        switch onEnum(of: account) {
        case .signedIn: return "已登录"
        case .signedOut: return "未登录"
        case .codeSent: return "待验证"
        case .error: return "账号异常 · 去检查"
        }
    }

    private var feedbackStatus: String {
        guard let watch = dashboard.feedbackWatch else { return "" }
        if watch.unreadCount > 0 { return "\(watch.unreadCount) 条新回复" }
        if watch.pendingOutboxCount > 0 { return "\(watch.pendingOutboxCount) 条待同步" }
        if watch.activeTicketCount > 0 { return "\(watch.activeTicketCount) 条处理中" }
        return ""
    }
}
