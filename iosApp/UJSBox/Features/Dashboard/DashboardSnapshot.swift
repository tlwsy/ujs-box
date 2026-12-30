import SwiftUI
@preconcurrency import UJSBoxShared

/// View-only projections of the shared flows. No message bodies, login forms or local persistence.
@MainActor
@Observable
final class DashboardSnapshot {
    var latestTodaySummary: TodayScheduleSummary?
    var latestAcademicTermLabel = "当前学期"
    struct Load {
        let loading: Bool
        let refreshing: Bool
        let error: DomainError?
        var busy: Bool { loading || refreshing }
        static var initial: Load { Load(loading: true, refreshing: false, error: nil) }
    }

    private(set) var activeScope: String?
    private(set) var offline = false
    var hasCampusAccess: Bool { activeScope != nil }
    var connected: Bool { hasCampusAccess && !offline }
    var accountLabel = "未登录"
    var authState: CampusAuthUiState?
    var autoLogin: CampusAutoLoginStatus = CampusAutoLoginPresentation.emptyStatus()
    var laundrySheets: Set<UjsSession.AppTab> = []
    var networkLabel = "自动"
    var authConflict: DomainErrorVpnConflict?
    var academic: AcademicUiState?
    var examSnapshot: ExamCountdownWidgetSnapshot?
    var volunteer: VolunteerHeadlineSnapshot?
    var volunteerLoad = Load.initial
    var mail: MailHeadlineSnapshot?
    var mailLoad = Load.initial
    var water: WaterSessionUiState?
    var laundry: PangguaiUiState?
    var waterAccount: QuzhiAccountState?
    var laundryAccount: PangguaiAuthState?
    var bus: BusUiState?
    var study: EmptyClassroomUiState?
    var studyHeadline: EmptyClassroomHeadline?
    var parcel: ParcelHeadlineSnapshot?
    var bath: BathHeadlineSnapshot?
    var card: CardHeadlineSnapshot?
    var cardState: CardUiState?
    var feedbackWatch: FeedbackWatchUiState?

    func setCampusScope(_ scope: String?, offline: Bool) {
        self.offline = scope != nil && offline
        guard scope != activeScope else { return }
        activeScope = scope
        if scope == nil { accountLabel = autoLogin.sessionKickedOut ? "会话已下线" : (autoLogin.hasLoggedInBefore ? "当前线路未连接" : "未登录") }
        volunteer = nil
        volunteerLoad = .initial
        mail = nil
        mailLoad = .initial
        study = nil
        studyHeadline = nil
        card = nil
        cardState = nil
    }

    func clearLocalCampusSchedule() {
        academic = nil
        examSnapshot = nil
        latestTodaySummary = nil
        latestAcademicTermLabel = "当前学期"
    }

    func refreshCampusBadges(using session: UjsSession) async {
        guard let owner = activeScope else { return }
        if offline {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
            return
        }
        if !volunteerLoad.busy { session.volunteerViewModel.refresh(ignore: false) }
        if !mailLoad.busy { session.mailViewModel.refreshHeadline() }
        session.cardViewModel.onEvent(event: CardUiEventRefresh.shared)
        for await value in session.volunteerViewModel.state {
            guard !Task.isCancelled, owner == activeScope else { return }
            if !value.loading && !value.refreshing { break }
        }
        for await value in session.mailViewModel.state {
            guard !Task.isCancelled, owner == activeScope else { return }
            if !value.loading && !value.refreshing { break }
        }
    }

    func updateIdentity(_ state: CampusAuthUiState) {
        authState = state
        authConflict = nil
        let mode: CampusNetworkMode
        switch onEnum(of: state) {
        case .authenticated(let value):
            mode = value.networkMode
            accountLabel = value.studentId.count > 4 ? "•••• \(value.studentId.suffix(4))" : "已认证"
        case .signedOut(let value):
            mode = value.networkMode
            if autoLogin.isAutoLoginPaused {
                accountLabel = "自动登录已暂停"
            } else if autoLogin.sessionKickedOut {
                accountLabel = "会话已下线"
            } else if autoLogin.hasLoggedInBefore {
                accountLabel = "当前线路未连接"
            } else {
                accountLabel = "未登录"
            }
        case .signingIn(let value):
            mode = value.networkMode
            accountLabel = autoLogin.hasLoggedInBefore ? "正在重连" : "正在认证"
        case .captchaRequired(let value):
            mode = value.networkMode
            accountLabel = "待完成验证"
        case .sliderCaptchaRequired(let value):
            mode = value.networkMode
            accountLabel = "待完成滑块验证"
        case .webLoginRequired(let value):
            mode = value.networkMode
            accountLabel = "待完成网页认证"
        case .vpnConflict(let value):
            mode = value.networkMode
            accountLabel = "请检查校园网或 VPN"
            authConflict = value.error
        case .error(let value):
            mode = value.networkMode
            accountLabel = "请检查校内登录状态"
        }
        switch mode {
        case .auto: networkLabel = "自动"
        case .campusDirect: networkLabel = "校园直连"
        case .webvpn: networkLabel = "WebVPN"
        }
    }

    func updateAutoLogin(_ status: CampusAutoLoginStatus) {
        autoLogin = status
        if let state = authState {
            updateIdentity(state)
        }
    }

    var grades: GradesUiState? {
        guard hasCampusAccess, let academic, case .content(let value) = onEnum(of: academic) else { return nil }
        return value.gradesState
    }

    struct WaterActivity {
        let title: String
        let subtitle: String
        let order: WaterSessionSnapshot
        let warning: Bool
    }

    var waterActivity: WaterActivity? {
        guard let water else { return nil }
        switch onEnum(of: water) {
        case .starting(let value):
            return WaterActivity(
                title: "正在开水",
                subtitle: "进入控水页查看进度，或直接按机身停止键。",
                order: value.session,
                warning: false
            )
        case .dispensing(let value):
            return WaterActivity(
                title: "出水中",
                subtitle: "进入控水页停水，或直接按机身停止键。",
                order: value.session,
                warning: false
            )
        case .stoppingConfirming(let value):
            return WaterActivity(
                title: "结算中…",
                subtitle: "正在自动核对消费账单，完成后自动刷新。",
                order: value.session,
                warning: false
            )
        case .reconcilingUnsettled(let value):
            if value.isAutoReconciling {
                return WaterActivity(
                    title: "结算中…",
                    subtitle: "正在自动核对消费账单，完成后自动刷新。",
                    order: value.session,
                    warning: false
                )
            }
            return WaterActivity(
                title: "未结算 · 待核对",
                subtitle: "请进入控水页核对订单，以设备或云端回执为准。",
                order: value.session,
                warning: true
            )
        case .blePermissionNeeded(let value):
            return WaterActivity(
                title: "弱网 · 待授权核对",
                subtitle: "请进入控水页核对订单，以设备或云端回执为准。",
                order: value.session,
                warning: true
            )
        case .loading, .idle, .settled, .error, .maintenance: return nil
        }
    }

    var laundryActivities: [LaundryDeviceSummary] {
        guard let laundry, case .content(let value) = onEnum(of: laundry) else { return [] }
        return value.devices.filter { $0.reminder != nil || ($0.canFollow && !value.isOfflineCached) }
    }

    func badge(for key: String) -> String? {
        switch key {
        case "volunteer":
            guard hasCampusAccess else { return nil }
            guard let summary = volunteer?.summary else { return volunteerLoad.error != nil ? "更新失败" : nil }
            return "\(summary.totalHours) h" + (summary.fromCache ? " · 缓存" : "")
        case "mail":
            guard hasCampusAccess else { return nil }
            guard let mail, mail.available else { return mailLoad.error != nil ? "更新失败" : nil }
            return "\(mail.totalUnread) 未读" + (mail.fromCache || mailLoad.error != nil ? " · 缓存" : "")
        case "water":
            if let waterActivity { return waterActivity.title }
            if let water {
                if case .maintenance = onEnum(of: water) { return "维护中" }
                if case .error = onEnum(of: water) { return "状态异常" }
            }
        case "laundry":
            if let laundry {
                if case .maintenance = onEnum(of: laundry) { return "维护中" }
                if case .error = onEnum(of: laundry) { return "更新失败" }
            }
            if !laundryActivities.isEmpty { return "计时中" }
        case "bus":
            if let bus, case .maintenance = onEnum(of: bus) { return "维护中" }
        case "study":
            if hasCampusAccess, let studyHeadline, studyHeadline.available, let count = studyHeadline.availableCount {
                let filter: EmptyClassroomFilterState? = {
                    guard let study else { return nil }
                    switch onEnum(of: study) {
                    case .content(let value): return value.filter
                    case .empty(let value): return value.filter
                    default: return nil
                    }
                }()
                let todayIso = StudyDateFormatting.todayIso()
                let isCurrentSlot = filter?.selectedDateIso == todayIso && filter?.activePresetId == "now"
                let prefix: String
                if isCurrentSlot {
                    prefix = ""
                } else if let selectedIso = filter?.selectedDateIso, selectedIso != todayIso {
                    prefix = "\(StudyDateFormatting.relativeDateLabel(selectedIso)) "
                } else if !studyHeadline.periodSummary.isEmpty {
                    prefix = "\(studyHeadline.periodSummary) "
                } else {
                    prefix = ""
                }
                return "\(prefix)\(count.intValue) 间空闲" + (studyHeadline.fromCache ? " · 缓存" : "")
            }
            return nil
        case "parcel":
            if let parcel {
                if parcel.isMaintenance { return "维护中" }
                if parcel.pendingCount > 0 { return "\(parcel.pendingCount) 件待取" }
                if parcel.inTransitCount > 0 { return "\(parcel.inTransitCount) 件在途" }
            }
        case "bath":
            if let bath {
                if bath.isMaintenance { return "维护中" }
                if bath.isLowBalance {
                    let lowFen = [bath.logisticsBalanceFen?.int64Value, bath.campusBalanceFen?.int64Value]
                        .compactMap { $0 }
                        .min()
                    return lowFen.map { "低余额 \(BathPresentation.formatYuan($0))" } ?? "低余额"
                }
                if bath.available, let fen = bath.logisticsBalanceFen?.int64Value ?? bath.campusBalanceFen?.int64Value {
                    return BathPresentation.formatYuan(fen) + (bath.isFromCache ? " · 缓存" : "")
                }
            }
        case "card":
            guard hasCampusAccess, let card, card.available else { return nil }
            if card.isLowBalance, let fen = card.balanceFen {
                return "低余额 ¥\(cardFormatYuan(fen.int64Value))"
            }
            if card.isLowElectricity, let kwh = card.remainingKwh {
                return "低电量 \(cardFormatKwh(kwh.doubleValue))度"
            }
            if let fen = card.balanceFen {
                return "¥\(cardFormatYuan(fen.int64Value))" + (card.fromCache ? " · 缓存" : "")
            }
        default: break
        }
        return nil
    }
}

/// One subscription per flow for all three surfaces, independent of the selected tab.
struct DashboardSubscriptions: ViewModifier {
    @Environment(UjsSession.self) private var session
    @Environment(\.scenePhase) private var scenePhase
    let dashboard: DashboardSnapshot
    let covered: Bool

    private var monitorLaundry: Bool {
        guard scenePhase == .active, !covered else { return false }
        if session.visibleService == .laundry { return !dashboard.laundrySheets.contains(session.selectedTab) }
        return session.selectedTab == .today && session.visibleService == nil && !dashboard.laundryActivities.isEmpty
    }

    private var activeScope: String? { dashboard.activeScope }

    func body(content: Content) -> some View {
        content
            .environment(dashboard)
            .onChange(of: monitorLaundry, initial: true) { _, active in
                session.pangguaiViewModel.setMonitoring(active: active)
            }
            .onDisappear { session.pangguaiViewModel.setMonitoring(active: false) }
            .task {
                for await value in session.campusAuthViewModel.state {
                    guard !Task.isCancelled else { return }
                    dashboard.updateIdentity(value)
                }
            }
            .task {
                for await value in session.campusAuthViewModel.autoLoginStatus {
                    guard !Task.isCancelled else { return }
                    dashboard.updateAutoLogin(value)
                }
            }
            .task(id: activeScope) {
                guard let owner = activeScope else { return }
                for await value in session.volunteerViewModel.state {
                    guard !Task.isCancelled, dashboard.activeScope == owner else { return }
                    dashboard.volunteerLoad = .init(loading: value.loading, refreshing: value.refreshing, error: value.error)
                }
            }
            .task(id: activeScope) {
                guard let owner = activeScope else { return }
                // Unlike the detail list, the headline is independent of the current activity filters.
                for await value in session.volunteerViewModel.headline {
                    guard !Task.isCancelled, dashboard.activeScope == owner else { return }
                    dashboard.volunteer = value
                }
            }
            .task(id: activeScope) {
                guard let owner = activeScope else { return }
                for await value in session.mailViewModel.state {
                    guard !Task.isCancelled, dashboard.activeScope == owner else { return }
                    dashboard.mailLoad = .init(loading: value.loading, refreshing: value.refreshing, error: value.error)
                }
            }
            .task(id: activeScope) {
                guard let owner = activeScope else { return }
                for await value in session.mailViewModel.headline {
                    guard !Task.isCancelled, dashboard.activeScope == owner else { return }
                    dashboard.mail = value.available ? value : nil
                }
            }
            .task {
                for await value in session.pangguaiViewModel.state {
                    guard !Task.isCancelled else { return }
                    dashboard.laundry = value
                }
            }
            .task {
                for await value in session.pangguaiViewModel.authState {
                    guard !Task.isCancelled else { return }
                    dashboard.laundryAccount = value
                }
            }
            .task {
                for await value in session.quzhiViewModel.accountState {
                    guard !Task.isCancelled else { return }
                    dashboard.waterAccount = value
                }
            }
            .task {
                for await value in session.busViewModel.state {
                    guard !Task.isCancelled else { return }
                    dashboard.bus = value
                }
            }
            .task(id: activeScope) {
                guard let owner = activeScope else { return }
                for await value in session.emptyClassroomViewModel.state {
                    guard !Task.isCancelled, dashboard.activeScope == owner else { return }
                    dashboard.study = value
                }
            }
            .task(id: activeScope) {
                guard let owner = activeScope else { return }
                for await value in session.emptyClassroomViewModel.headline {
                    guard !Task.isCancelled, dashboard.activeScope == owner else { return }
                    dashboard.studyHeadline = value
                }
            }
            .task(id: activeScope) {
                guard let owner = activeScope else { return }
                for await value in session.cardViewModel.headline {
                    guard !Task.isCancelled, dashboard.activeScope == owner else { return }
                    dashboard.card = value.available ? value : nil
                }
            }
            .task(id: activeScope) {
                guard let owner = activeScope else { return }
                for await value in session.cardViewModel.state {
                    guard !Task.isCancelled, dashboard.activeScope == owner else { return }
                    dashboard.cardState = value
                }
            }
            .task {
                for await value in session.parcelViewModel.headline {
                    guard !Task.isCancelled else { return }
                    dashboard.parcel = value
                }
            }
            .task {
                for await value in session.bathViewModel.headline {
                    guard !Task.isCancelled else { return }
                    dashboard.bath = value
                }
            }
            .task {
                for await value in session.container.feedbackReplyMonitor.state {
                    guard !Task.isCancelled else { return }
                    dashboard.feedbackWatch = value
                }
            }
    }
}
