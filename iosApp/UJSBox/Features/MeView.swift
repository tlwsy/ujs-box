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

    private struct PendingLogoutItem: Identifiable {
        let service: AppAccountService
        let title: String
        let hint: String
        var id: String { service.name }
    }

    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    @Environment(\.dynamicTypeSize) private var typeSize
    let hub: CampusHubState?
    let uxPrefs: AppUxPreferencesState
    let updateState: AppUpdateUiState?
    @Binding var autoSyncCourse: Bool
    let onLogin: () -> Void
    var onTriggerAutoLogin: (() -> Void)? = nil
    let onDiagnostics: (() -> Void)?
    @State private var activeSheet: ActiveSheet?
    @State private var pendingSheet: ActiveSheet?
    @State private var pendingLoginAfterSheet = false
    @State private var pendingRouteAfterSheet: UjsSession.ServiceRoute?
    @State private var editingGoal = false
    @State private var hours = ""
    @State private var pendingLogout: PendingLogoutItem?
    @State private var logoutBlockedMessage: String?
    @State private var logoutNotice: String?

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
            Section {
                campusAccountRow
                account(
                    .card,
                    name: "校园一卡通",
                    symbol: "creditcard",
                    status: cardStatus,
                    alert: cardNeedsAttention,
                    logoutService: dashboard.card?.available == true ? .card : nil
                )
                account(
                    .water,
                    name: "趣智饮水",
                    symbol: "drop",
                    status: waterStatus,
                    alert: waterNeedsAttention,
                    logoutService: isWaterSignedIn ? .quzhi : nil
                )
                account(
                    .bath,
                    name: "洗浴热水",
                    symbol: "shower",
                    status: bathStatus,
                    alert: false,
                    logoutService: dashboard.bath?.available == true ? .bath : nil
                )
                account(
                    .laundry,
                    name: "胖乖洗衣",
                    symbol: "washer",
                    status: laundryStatus,
                    alert: laundryNeedsAttention,
                    logoutService: isLaundrySignedIn ? .pangguai : nil
                )
                account(
                    .parcel,
                    name: "驿站取件",
                    symbol: "shippingbox",
                    status: parcelStatus,
                    alert: false,
                    logoutService: parcelHasOfficialSession ? .parcel : nil
                )
            } header: {
                Text("账号中心")
            } footer: {
                if let logoutNotice {
                    Text(logoutNotice)
                        .foregroundStyle(.tint)
                } else {
                    Text("左滑或长按已登录服务可快捷退出单个账号。")
                }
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
                    LabeledContent {
                        HStack(spacing: UjsSpacing.xs) {
                            if updateState?.hasUnreadUpdateBadge == true {
                                Circle()
                                    .fill(UjsSemanticColors.successTint)
                                    .frame(width: UjsSpacing.sm, height: UjsSpacing.sm)
                                Text("有新版本")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    } label: {
                        Label("关于 UJS Box", systemImage: "info.circle")
                    }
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
            } else if let route = pendingRouteAfterSheet {
                pendingRouteAfterSheet = nil
                session.paths[.me] = [route]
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
                    },
                    onOpenWater: {
                        pendingRouteAfterSheet = .water
                    }
                )
            case .about:
                SettingsAboutSheetView(
                    updateState: updateState,
                    onOpenFeedback: { pendingRouteAfterSheet = .feedback },
                    onOpenGuide: { pendingSheet = .guide }
                )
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
        .alert(
            "退出\(pendingLogout?.title ?? "账号")？",
            isPresented: Binding(
                get: { pendingLogout != nil },
                set: { if !$0 { pendingLogout = nil } }
            ),
            presenting: pendingLogout
        ) { item in
            Button("取消", role: .cancel) {
                pendingLogout = nil
            }
            Button("退出登录", role: .destructive) {
                pendingLogout = nil
                performQuickLogout(item)
            }
        } message: { item in
            Text(item.hint)
        }
        .alert(
            "暂不可退出趣智饮水",
            isPresented: Binding(
                get: { logoutBlockedMessage != nil },
                set: { if !$0 { logoutBlockedMessage = nil } }
            ),
            presenting: logoutBlockedMessage
        ) { _ in
            Button("前往趣智饮水核对") {
                logoutBlockedMessage = nil
                session.paths[.me] = [.water]
            }
            Button("知道了", role: .cancel) {
                logoutBlockedMessage = nil
            }
        } message: { message in
            Text(message)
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
        let autoLogin = dashboard.autoLogin
        let signedOutNotice = CampusAutoLoginPresentation.signedOutNotice(from: dashboard.authState)
        let subtitle: String = {
            if dashboard.offline { return "仅显示缓存，下拉重试连接" }
            if autoLogin.isAutoLoggingIn { return "正在自动恢复校内连接…" }
            if dashboard.connected {
                if autoLogin.isAutoLoginPaused { return "已连接 · 自动登录已暂停，点击查看" }
                if autoLogin.autoLoginEnabled { return "已连接 · 已开启自动登录" }
                return "管理登录、自动登录与网络通道"
            }
            if autoLogin.sessionKickedOut {
                return autoLogin.lastFailure?.userMessage
                    ?? signedOutNotice
                    ?? "可能因其他设备或网页登录下线，本地数据未丢失"
            }
            if autoLogin.hasLoggedInBefore {
                return autoLogin.lastFailure?.userMessage
                    ?? signedOutNotice
                    ?? "当前网络线路未连接，可切换线路或重新连接"
            }
            return "登录后查看个人校园数据"
        }()

        return HStack(spacing: UjsSpacing.md) {
            Button(action: onLogin) {
                HStack(spacing: UjsSpacing.md) {
                    Image(systemName: dashboard.connected ? "person.crop.circle.badge.checkmark" : "person.crop.circle")
                        .font(.largeTitle).foregroundStyle(.tint)
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text("江苏大学统一身份认证").font(.headline)
                        Text("\(dashboard.offline ? "离线模式" : dashboard.accountLabel) · \(dashboard.networkLabel)")
                            .font(.subheadline).monospacedDigit().foregroundStyle(.secondary).privacySensitive()
                        Text(subtitle)
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                    if dashboard.connected || dashboard.offline || !autoLogin.hasSavedCredentials || autoLogin.isAutoLoggingIn {
                        Image(systemName: "chevron.forward").font(.caption).foregroundStyle(.secondary)
                    }
                }
                .frame(minHeight: UjsTouchTarget.minimum)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if !dashboard.connected && !dashboard.offline && autoLogin.hasSavedCredentials && !autoLogin.isAutoLoggingIn {
                Button {
                    if let onTriggerAutoLogin {
                        onTriggerAutoLogin()
                    } else {
                        session.campusAuthViewModel.onEvent(event: CampusAuthUiEventTriggerAutoLogin.shared)
                    }
                } label: {
                    Text("一键重登")
                        .font(.subheadline.weight(.medium))
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
            }
        }
    }

    private var campusAccountRow: some View {
        let autoLogin = dashboard.autoLogin
        let statusText: String = {
            if autoLogin.isAutoLoggingIn { return "自动重连中…" }
            if dashboard.connected {
                if autoLogin.isAutoLoginPaused { return "已连接 · 自动登录已暂停" }
                if autoLogin.autoLoginEnabled { return "已连接 · 自动登录" }
                return "已连接"
            }
            if dashboard.offline { return "离线缓存" }
            if autoLogin.sessionKickedOut { return "会话已下线" }
            if autoLogin.hasLoggedInBefore { return "当前线路未连接" }
            return dashboard.accountLabel
        }()
        let needsAttention = dashboard.authConflict != nil || autoLogin.sessionKickedOut || autoLogin.isAutoLoginPaused

        return Button(action: onLogin) {
            LabeledContent {
                Text(statusText)
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(needsAttention ? UjsSemanticColors.dangerTint : .secondary)
            } label: {
                Label("统一身份认证", systemImage: "graduationcap")
            }
            .frame(minHeight: UjsTouchTarget.minimum)
        }
        .buttonStyle(.plain)
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if dashboard.hasCampusAccess || autoLogin.hasLoggedInBefore {
                Button(role: .destructive) {
                    promptLogout(.campus)
                } label: {
                    Label("退出", systemImage: "rectangle.portrait.and.arrow.right")
                }
            }
        }
        .contextMenu {
            if dashboard.hasCampusAccess || autoLogin.hasLoggedInBefore {
                Button(role: .destructive) {
                    promptLogout(.campus)
                } label: {
                    Label("退出统一身份认证", systemImage: "rectangle.portrait.and.arrow.right")
                }
            }
        }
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
        alert: Bool = false,
        logoutService: AppAccountService? = nil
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
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if let logoutService {
                Button(role: .destructive) {
                    promptLogout(logoutService)
                } label: {
                    Label("退出", systemImage: "rectangle.portrait.and.arrow.right")
                }
            }
        }
        .contextMenu {
            if let logoutService {
                Button(role: .destructive) {
                    promptLogout(logoutService)
                } label: {
                    Label("退出\(name)", systemImage: "rectangle.portrait.and.arrow.right")
                }
            }
        }
    }

    private func promptLogout(_ service: AppAccountService) {
        let title: String
        let hint: String
        switch service {
        case .campus:
            title = "统一身份认证"
            hint = "将退出江苏大学统一身份认证及关联的校内与校园卡会话，不影响趣智、胖乖或驿站取件登录。"
        case .card:
            title = "校园一卡通"
            hint = "仅清除校园一卡通授权与缓存，保留统一身份认证登录状态。"
        case .quzhi:
            title = "趣智饮水"
            hint = "将退出趣智饮水账号并清除本机饮水设备缓存；若存在未结算用水订单，系统将阻止退出。"
        case .bath:
            title = "洗浴热水"
            hint = "仅退出后勤洗浴账号，不影响趣智饮水与提醒设置。"
        case .pangguai:
            title = "胖乖洗衣"
            hint = "将退出胖乖生活账号，保留用于防重复下单的商户订单上下文。"
        case .parcel:
            title = "驿站取件"
            hint = "将清除淘宝/菜鸟官方网页会话与同步包裹，保留手动录入和短信导入的取件码。"
        }
        pendingLogout = PendingLogoutItem(service: service, title: title, hint: hint)
    }

    private func performQuickLogout(_ item: PendingLogoutItem) {
        logoutNotice = nil
        if item.service == .parcel {
            Task { @MainActor in
                logoutNotice = await performParcelTwoPhaseLogout()
            }
            return
        }
        Task { @MainActor in
            do {
                let result = try await session.accountManagement.signOut(service: item.service)
                switch onEnum(of: result) {
                case .success:
                    switch item.service {
                    case .bath:
                        session.bathViewModel.onEvent(event: BathUiEventRefresh.shared)
                    case .pangguai:
                        session.pangguaiViewModel.onEvent(event: PangguaiUiEventRefresh.shared)
                    case .card, .campus, .quzhi, .parcel:
                        break
                    }
                    logoutNotice = "已退出\(item.title)"
                case .blockedByUnsettledWater(let blocked):
                    logoutBlockedMessage = blocked.message
                case .failed(let failed):
                    logoutNotice = failed.message
                }
            } catch {
                logoutNotice = "退出\(item.title)失败，请重试。"
            }
        }
    }

    private func performParcelTwoPhaseLogout() async -> String {
        let activeSession = session
        let model = activeSession.parcelViewModel
        let token: Int64
        if case .content(let content) = onEnum(of: model.state.value),
           content.isLoggingOutOfficialSession,
           content.logoutRequestToken != 0 {
            token = content.logoutRequestToken
        } else {
            let previousToken: Int64
            if case .content(let content) = onEnum(of: model.state.value) {
                previousToken = content.logoutRequestToken
            } else {
                previousToken = 0
            }
            model.onEvent(event: ParcelUiEventRequestLogoutOfficialSession.shared)

            let tokenOutcome = await awaitParcelToken(
                activeSession: activeSession,
                previousToken: previousToken,
                timeoutSeconds: 4
            )
            switch tokenOutcome {
            case .token(let resolved):
                token = resolved
            case .failed(let message):
                return message
            }
        }
        ParcelWebSessionStore.shared.requestLogoutCleanup(for: model, token: token)
        return await awaitParcelLogoutCompletion(
            activeSession: activeSession,
            token: token,
            timeoutSeconds: 10
        )
    }

    private enum ParcelTokenWaitOutcome: Sendable {
        case token(Int64)
        case failed(String)
    }

    private func awaitParcelToken(
        activeSession: UjsSession,
        previousToken: Int64,
        timeoutSeconds: Int
    ) async -> ParcelTokenWaitOutcome {
        let deadline = Date().addingTimeInterval(TimeInterval(timeoutSeconds))
        while !Task.isCancelled && Date() < deadline {
            switch onEnum(of: activeSession.parcelViewModel.state.value) {
            case .content(let content):
                if content.logoutRequestToken != 0 && content.logoutRequestToken != previousToken {
                    return .token(content.logoutRequestToken)
                }
            case .maintenance:
                return .failed("驿站服务维护中，暂无法退出官方会话")
            case .error:
                return .failed("驿站服务暂不可用，请进入驿站取件页重试")
            case .loading:
                break
            }
            try? await Task.sleep(for: .milliseconds(100))
        }
        return Task.isCancelled
            ? .failed("已取消退出驿站取件")
            : .failed("驿站账号退出请求超时，请进入驿站取件页重试")
    }

    private func awaitParcelLogoutCompletion(
        activeSession: UjsSession,
        token: Int64,
        timeoutSeconds: Int
    ) async -> String {
        let deadline = Date().addingTimeInterval(TimeInterval(timeoutSeconds))
        while !Task.isCancelled && Date() < deadline {
            switch onEnum(of: activeSession.parcelViewModel.state.value) {
            case .content(let content):
                if content.logoutRequestToken == token && !content.isLoggingOutOfficialSession {
                    let err = content.inlineError?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                    if !err.isEmpty {
                        return err
                    }
                    if !content.hasNativeSession && !content.hasOfficialSessionHint {
                        do {
                            let confirmed = try await activeSession.parcelViewModel.confirmOfficialLogout(token: token)
                            if ((confirmed as Any) as? NSNumber)?.boolValue == true {
                                return "已退出驿站取件"
                            }
                        } catch {
                            return "清理官方网页会话失败，请重试"
                        }
                    }
                    return "清理官方网页会话失败，请重试"
                }
            case .maintenance:
                return "驿站服务维护中，清理状态未确认"
            case .error:
                return "驿站服务暂不可用，请进入驿站取件页核对会话状态"
            case .loading:
                break
            }
            try? await Task.sleep(for: .milliseconds(100))
        }
        return Task.isCancelled
            ? "已取消退出驿站取件"
            : "清理驿站官方网页会话超时，请进入驿站取件页重试"
    }

    private var notificationSummary: String {
        if uxPrefs.dndEnabled {
            return String(format: "免打扰 %02d:00–%02d:00", Int(uxPrefs.dndStartHour), Int(uxPrefs.dndEndHour))
        }
        return "提醒矩阵"
    }

    private var isWaterSignedIn: Bool {
        guard let account = dashboard.waterAccount else { return false }
        if case .signedIn = onEnum(of: account) { return true }
        return false
    }

    private var isLaundrySignedIn: Bool {
        guard let account = dashboard.laundryAccount else { return false }
        if case .signedIn = onEnum(of: account) { return true }
        return false
    }

    private var parcelHasOfficialSession: Bool {
        if case .content(let content) = onEnum(of: session.parcelViewModel.state.value) {
            return content.hasNativeSession || content.hasOfficialSessionHint
        }
        return false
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
        return parcelHasOfficialSession ? "已授权" : "独立授权"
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
