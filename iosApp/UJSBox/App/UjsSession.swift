import BackgroundTasks
import Foundation
import Observation
import UserNotifications
import WebKit
import WidgetKit
@preconcurrency import UJSBoxShared

enum AppFullWipeOutcome: Sendable {
    case success
    case blockedByUnsettledWater(String)
    case failed(String)
}

@MainActor
@Observable
final class UjsSession {
    struct AppTab: Hashable, Sendable {
        let key: String

        static let today = Self(key: "today")
        static let academic = Self(key: "academic")
        static let services = Self(key: "services")
        static let me = Self(key: "me")
    }

    enum ServiceRoute: String, Hashable {
        case mail, volunteer, water, bath, laundry, parcel, card, bus, study, feedback
    }

    var selectedTab: AppTab = .today
    var paths: [AppTab: [ServiceRoute]] = [:]
    // Only a direct tap on Today's scanner menu may request camera presentation.
    var requestedScanner: ServiceRoute?
    var showUnifiedScanner: Bool = false
    var pendingLoginPromptService: ServiceRoute?
    var pendingReauthFromDeepLink: Bool = false
    var pendingCardPaymentCode: Bool = false
    var visibleService: ServiceRoute? { paths[selectedTab]?.last }
    @ObservationIgnored var registeredTabs: [RootTabRegistration]

    let container: AppContainer
    var appUpdateViewModel: AppUpdateViewModel { container.appUpdateViewModel }
    var accountManagement: AppAccountManagementCoordinator { container.accountManagement }
    @ObservationIgnored var onRequestFullWipe: (@MainActor () async -> AppFullWipeOutcome)?
    let campusAuthViewModel: CampusAuthViewModel
    // Lazily created so cold background BGAppRefreshTask wakes never trigger a full AcademicViewModel term sync.
    @ObservationIgnored private let useFixtures: Bool
    @ObservationIgnored private var _academicViewModel: AcademicViewModel?
    var academicViewModel: AcademicViewModel {
        if let existing = _academicViewModel { return existing }
        let created = useFixtures ? AcademicViewModel() : container.makeAcademicViewModel()
        _academicViewModel = created
        return created
    }
    let emptyClassroomViewModel: EmptyClassroomViewModel
    let portalViewModel: PortalViewModel
    let campusHubViewModel: CampusHubViewModel
    let appUxPreferencesViewModel: AppUxPreferencesViewModel
    let volunteerViewModel: VolunteerViewModel
    let mailViewModel: MailViewModel
    let pangguaiViewModel: PangguaiViewModel
    let pangguaiNotifications = PangguaiNotifications()
    let academicNotifications = AcademicNotifications()
    let parcelNotifications = ParcelNotifications()
    let liveActivities = LiveActivityCoordinator()
    let quzhiViewModel: QuzhiViewModel
    let bathViewModel: BathViewModel
    let busViewModel: BusViewModel
    let parcelViewModel: ParcelViewModel
    let cardViewModel: CardViewModel
    let feedbackViewModel: FeedbackViewModel
    @ObservationIgnored private var feedbackNetworkMonitor: FeedbackNetworkMonitor?
    @ObservationIgnored private var cardAuthStates: [ObjectIdentifier: CardAuthRuntimeState] = [:]
    @ObservationIgnored private var cardRechargeStates: [ObjectIdentifier: CardRechargeRuntimeState] = [:]
    @ObservationIgnored private var notificationDelegate: UjsNotificationCenterDelegate?
    @ObservationIgnored private var pendingHighlightTask: Task<Void, Never>?

    private struct CardAuthRuntimeState {
        var started = false
        var settled = false
    }

    private struct CardRechargeRuntimeState {
        var started = false
        var handedToWechat = false
        var capturedOrderId: String?
        var settled = false
    }

    convenience init(tabs: [RootTabRegistration] = RootTabRegistration.all) {
        #if DEBUG
        let allowDebugLocalHttp = true
        #else
        let allowDebugLocalHttp = false
        #endif
        let feedbackConfig = FeedbackRelayEndpointConfig(
            baseUrl: FeedbackPresentation.relayBaseUrlFromInfoPlist(),
            fallbackGitHubIssuesUrl: FeedbackPresentation.fallbackGitHubIssuesUrl,
            allowDebugLocalHttp: allowDebugLocalHttp
        )
        let remoteConfigURL = (Bundle.main.object(forInfoDictionaryKey: "UJSBoxRemoteConfigURL") as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let updateFeedURL = (Bundle.main.object(forInfoDictionaryKey: "UJSBoxUpdateFeedURL") as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        self.init(dependencies: PlatformDependencies(
            database: DatabaseDriverFactory(),
            network: NetworkPlatformContext(),
            laundrySigner: QiekjRequestSigner.companion.defaultClient(),
            laundryOrderAuthority: PangguaiLocationAuthorizer.makeAuthority(),
            laundryPhoneBrand: "Apple",
            feedbackRelayEndpoint: feedbackConfig,
            remoteConfigEndpoint: RemoteConfigEndpointConfig(
                primaryUrl: remoteConfigURL?.isEmpty == false ? remoteConfigURL : nil
            ),
            updateFeedUrl: updateFeedURL?.isEmpty == false ? updateFeedURL : nil
        ), tabs: tabs)
    }

    private init(
        dependencies: PlatformDependencies,
        useFixtures: Bool = false,
        tabs: [RootTabRegistration] = RootTabRegistration.all
    ) {
        self.registeredTabs = tabs
        self.selectedTab = tabs.first?.id ?? .today
        self.useFixtures = useFixtures
        let appContainer = AppContainer(platformDependencies: dependencies)
        self.container = appContainer
        self.campusAuthViewModel = appContainer.makeCampusAuthViewModel()
        self.emptyClassroomViewModel = useFixtures ? EmptyClassroomViewModel() : appContainer.makeEmptyClassroomViewModel()
        self.portalViewModel = appContainer.makePortalViewModel()
        self.campusHubViewModel = appContainer.makeCampusHubViewModel()
        self.appUxPreferencesViewModel = appContainer.makeAppUxPreferencesViewModel()
        self.volunteerViewModel = appContainer.makeVolunteerViewModel()
        self.mailViewModel = appContainer.makeMailViewModel()
        self.pangguaiViewModel = useFixtures
            ? PangguaiViewModel(entry: PangguaiModuleEntry(config: appContainer.remoteConfigStore))
            : appContainer.makePangguaiViewModel()
        self.quzhiViewModel = appContainer.makeQuzhiViewModel()
        self.bathViewModel = appContainer.makeBathViewModel()
        self.busViewModel = appContainer.makeBusViewModel()
        self.parcelViewModel = appContainer.makeParcelViewModel()
        self.cardViewModel = appContainer.makeCardViewModel()
        self.feedbackViewModel = appContainer.makeFeedbackViewModel()

        if !useFixtures {
            UjsCrashReporter.shared.attachBreadcrumbSink(to: appContainer.diagnosticLogStore)
            let delegate = UjsNotificationCenterDelegate { [weak self] url in
                self?.handleDeepLink(url)
            }
            self.notificationDelegate = delegate
            UNUserNotificationCenter.current().delegate = delegate
            self.feedbackNetworkMonitor = FeedbackNetworkMonitor { [weak self] in
                self?.feedbackViewModel.onEvent(event: FeedbackUiEventNetworkRestored.shared)
            }
            appContainer.triggerRemoteConfigRefresh()
            checkUpdateOnLaunchIfDue()
        }
    }

    func checkUpdateOnLaunchIfDue() {
        guard !useFixtures else { return }
        let version = (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String) ?? ""
        let nowMillis = Int64(Date().timeIntervalSince1970 * 1000)
        appUpdateViewModel.checkOnLaunchIfDue(currentVersion: version, nowEpochMillis: nowMillis)
    }

    func clearPlatformDataAfterWipe() async -> String? {
        pendingHighlightTask?.cancel()
        pendingHighlightTask = nil
        feedbackNetworkMonitor?.stop()
        feedbackNetworkMonitor = nil

        await WKWebsiteDataStore.default().removeData(
            ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
            modifiedSince: .distantPast
        )
        let (parcelCleared, parcelError) = await ParcelWebSessionStore.shared.clearIsolatedStore()

        let center = UNUserNotificationCenter.current()
        center.removeAllPendingNotificationRequests()
        center.removeAllDeliveredNotifications()
        BGTaskScheduler.shared.cancelAllTaskRequests()

        await liveActivities.endAllActivities()

        _ = TimetableWidgetBridge.clearSnapshot()
        _ = ExamCountdownWidgetBridge.clearSnapshot()
        _ = ParcelWidgetBridge.clearSnapshot()
        AcademicCalendarBridge.clearLocalExportFilesAndMetadata()

        if let groupID = Bundle.main.object(forInfoDictionaryKey: "UJSBoxAppGroupID") as? String, !groupID.isEmpty {
            UserDefaults(suiteName: groupID)?.removePersistentDomain(forName: groupID)
        } else {
            UserDefaults(suiteName: "group.com.ujsbox.app")?.removePersistentDomain(forName: "group.com.ujsbox.app")
        }
        UserDefaults.standard.removeObject(forKey: "ujs_academic_auto_live_activity")
        UserDefaults.standard.removeObject(forKey: "ujs_academic_view_mode")
        UserDefaults.standard.removeObject(forKey: "ujs_diagnostics_entry_enabled")
        UserDefaults.standard.removeObject(forKey: "ujs_developer_mode_enabled")

        WidgetCenter.shared.reloadAllTimelines()
        UjsCrashReporter.shared.clearAll()

        if !parcelCleared {
            let detail = parcelError ?? "驿站隔离网页会话未完全清除"
            return "本机账号与业务数据已重置，但部分系统网页缓存未完全确认清理：\(detail)。建议彻底关闭并重启应用。"
        }
        return nil
    }

    func handleDeepLink(_ url: URL, in tabs: [RootTabRegistration]? = nil) {
        let activeTabs = tabs ?? registeredTabs
        guard url.scheme?.lowercased() == "ujsbox", let host = url.host?.lowercased() else { return }
        if host == "safepay" {
            PangguaiAlipayBridge.shared.handleOpenURL(url)
            return
        }
        if host == "scan" {
            requestedScanner = nil
            pendingLoginPromptService = nil
            showUnifiedScanner = true
            return
        }
        if host == "feedback" {
            let targetTab: AppTab = activeTabs.contains(where: { $0.id == .me }) ? .me : (activeTabs.first?.id ?? .me)
            open(targetTab, route: .feedback, in: activeTabs)
            let idParam = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                .queryItems?
                .first(where: { $0.name == "id" })?
                .value?
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if let idParam, !idParam.isEmpty {
                feedbackViewModel.onEvent(event: FeedbackUiEventOpenDetail(id: idParam))
            } else {
                feedbackViewModel.onEvent(event: FeedbackUiEventCloseDetail.shared)
            }
            return
        }
        if let tab = RootTabRegistration.resolve(host: host, in: activeTabs) {
            open(tab, in: activeTabs)
            if tab == .academic,
               let components = URLComponents(url: url, resolvingAgainstBaseURL: false) {
                let queryItems = components.queryItems ?? []
                let tabParam = queryItems.first(where: { $0.name == "tab" })?.value?.lowercased()
                let highlightParam = queryItems.first(where: { $0.name == "highlight" })?.value
                let reauthParam = queryItems.first(where: { $0.name == "reauth" })?.value?.lowercased()

                if tabParam == "grades" {
                    academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: .grades))
                    if let highlightParam, !highlightParam.isEmpty {
                        let targetKey: String? = highlightParam.lowercased() == "unseen"
                            ? nil
                            : highlightParam
                        focusHighlightedGradeWhenReady(recordKey: targetKey)
                    }
                } else if tabParam == "exams" {
                    academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: .exams))
                }
                if reauthParam == "1" || reauthParam == "true" {
                    pendingReauthFromDeepLink = true
                }
            }
        } else if let route = ServiceRoute(rawValue: host == "life" ? "water" : host),
                  activeTabs.contains(where: { $0.id == .services }) {
            if route == .parcel,
               let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
               let tabParam = components.queryItems?.first(where: { $0.name == "tab" })?.value?.lowercased() {
                if tabParam == "identity" {
                    parcelViewModel.onEvent(event: ParcelUiEventSelectTab(tab: .identityCode))
                } else if tabParam == "pickup" {
                    parcelViewModel.onEvent(event: ParcelUiEventSelectTab(tab: .pickupCodes))
                }
            }
            if route == .card,
               let components = URLComponents(url: url, resolvingAgainstBaseURL: false) {
                let queryItems = components.queryItems ?? []
                let tabParam = queryItems.first(where: { $0.name == "tab" })?.value?.lowercased()
                let actionParam = queryItems.first(where: { $0.name == "action" })?.value?.lowercased()
                let openPaycode = actionParam == "paycode" || actionParam == "code"
                if openPaycode {
                    cardViewModel.onEvent(event: CardUiEventSelectSection(section: .overview))
                } else if tabParam == "electricity" {
                    cardViewModel.onEvent(event: CardUiEventSelectSection(section: .electricity))
                } else if tabParam == "bills" {
                    cardViewModel.onEvent(event: CardUiEventSelectSection(section: .bills))
                } else if tabParam == "overview" {
                    cardViewModel.onEvent(event: CardUiEventSelectSection(section: .overview))
                }
                open(.services, route: .card, in: activeTabs)
                if openPaycode {
                    pendingCardPaymentCode = true
                }
                return
            }
            open(.services, route: route, in: activeTabs)
        }
    }

    func openUnifiedScanner() {
        showUnifiedScanner = true
    }

    func openCardPaymentCode() {
        cardViewModel.onEvent(event: CardUiEventSelectSection(section: .overview))
        cleanupBeforeNavigating(to: selectedTab, route: .card)
        pendingCardPaymentCode = true
        paths[selectedTab] = [.card]
    }

    func openQuickAction(_ target: CampusActionTarget) {
        switch target {
        case .scan:
            openUnifiedScanner()
        case .cardPaymentCode:
            openCardPaymentCode()
        case .cardElectricity:
            cardViewModel.onEvent(event: CardUiEventSelectSection(section: .electricity))
            cleanupBeforeNavigating(to: selectedTab, route: .card)
            paths[selectedTab] = [.card]
        case .cardBills:
            cardViewModel.onEvent(event: CardUiEventSelectSection(section: .bills))
            cleanupBeforeNavigating(to: selectedTab, route: .card)
            paths[selectedTab] = [.card]
        case .parcelIdentityCode:
            parcelViewModel.onEvent(event: ParcelUiEventSelectTab(tab: .identityCode))
            cleanupBeforeNavigating(to: selectedTab, route: .parcel)
            paths[selectedTab] = [.parcel]
        case .parcelPickupCodes:
            parcelViewModel.onEvent(event: ParcelUiEventSelectTab(tab: .pickupCodes))
            cleanupBeforeNavigating(to: selectedTab, route: .parcel)
            paths[selectedTab] = [.parcel]
        case .academicTimetable:
            open(.academic)
            academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: .timetable))
            academicViewModel.onEvent(event: AcademicUiEventJumpToToday.shared)
        case .academicGrades:
            open(.academic)
            academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: .grades))
        case .academicExams:
            open(.academic)
            academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: .exams))
        case .waterControl:
            cleanupBeforeNavigating(to: selectedTab, route: .water)
            paths[selectedTab] = [.water]
        case .bathCode:
            cleanupBeforeNavigating(to: selectedTab, route: .bath)
            paths[selectedTab] = [.bath]
        case .laundryReminder:
            cleanupBeforeNavigating(to: selectedTab, route: .laundry)
            paths[selectedTab] = [.laundry]
        case .studyClassroom:
            cleanupBeforeNavigating(to: selectedTab, route: .study)
            paths[selectedTab] = [.study]
        case .busMap:
            cleanupBeforeNavigating(to: selectedTab, route: .bus)
            paths[selectedTab] = [.bus]
        case .mailInbox:
            cleanupBeforeNavigating(to: selectedTab, route: .mail)
            paths[selectedTab] = [.mail]
        case .volunteerHours:
            cleanupBeforeNavigating(to: selectedTab, route: .volunteer)
            paths[selectedTab] = [.volunteer]
        case .accountCenter, .settings:
            open(.me)
        }
    }

    func openServiceFromScan(_ route: ServiceRoute, needsLoginPrompt: Bool) {
        cleanupBeforeNavigating(to: selectedTab, route: route)
        pendingLoginPromptService = needsLoginPrompt ? route : nil
        paths[selectedTab] = [route]
    }

    func open(_ tab: AppTab, route: ServiceRoute? = nil, in tabs: [RootTabRegistration]? = nil) {
        let activeTabs = tabs ?? registeredTabs
        // Replace only the target stack. Repeated widget taps must not stack duplicate screens.
        cleanupBeforeNavigating(to: tab, route: route)
        paths[tab] = route.map { [$0] } ?? []
        selectedTab = tab
        activeTabs.first { $0.id == tab }?.onOpen(self, route)
    }

    private func cleanupBeforeNavigating(to tab: AppTab, route: ServiceRoute?) {
        pendingHighlightTask?.cancel()
        pendingHighlightTask = nil
        requestedScanner = nil
        showUnifiedScanner = false
        pendingLoginPromptService = nil
        pendingCardPaymentCode = false
        portalViewModel.onEvent(event: PortalUiEventDismissLaunchPlan.shared)
        let leavingBath = (paths[tab]?.contains(.bath) == true || visibleService == .bath) && route != .bath
        if route != .card {
            cleanupCardSession()
        }
        if leavingBath {
            bathViewModel.onEvent(event: BathUiEventCancelDryerCode.shared)
        }
        let leavingFeedback = (paths[tab]?.contains(.feedback) == true || visibleService == .feedback) && route != .feedback
        if leavingFeedback {
            feedbackViewModel.onEvent(event: FeedbackUiEventCloseDetail.shared)
        }
    }

    func isCardAuthPlanSettled(_ plan: CardWebAuthPlan) -> Bool {
        cardAuthStates[ObjectIdentifier(plan)]?.settled == true
    }

    func tryBeginCardAuthLaunch(_ plan: CardWebAuthPlan) -> Bool {
        let id = ObjectIdentifier(plan)
        var state = cardAuthStates[id] ?? CardAuthRuntimeState()
        guard !state.started, !state.settled else { return false }
        state.started = true
        cardAuthStates[id] = state
        return true
    }

    func markCardAuthPlanSettled(_ plan: CardWebAuthPlan) {
        let id = ObjectIdentifier(plan)
        var state = cardAuthStates[id] ?? CardAuthRuntimeState()
        state.settled = true
        cardAuthStates[id] = state
    }

    func isCardRechargeSettled(_ plan: CardRechargeLaunchPlan) -> Bool {
        cardRechargeStates[ObjectIdentifier(plan)]?.settled == true
    }

    func tryBeginCardRechargeLaunch(_ plan: CardRechargeLaunchPlan) -> Bool {
        let id = ObjectIdentifier(plan)
        var state = cardRechargeStates[id] ?? CardRechargeRuntimeState()
        guard !state.started, !state.handedToWechat, !state.settled else { return false }
        state.started = true
        cardRechargeStates[id] = state
        return true
    }

    func isCardRechargeHandedToWechat(_ plan: CardRechargeLaunchPlan) -> Bool {
        cardRechargeStates[ObjectIdentifier(plan)]?.handedToWechat == true
    }

    func recordCardCheckoutOrderId(_ plan: CardRechargeLaunchPlan, orderId: String) {
        let id = ObjectIdentifier(plan)
        var state = cardRechargeStates[id] ?? CardRechargeRuntimeState()
        guard !state.settled else { return }
        state.capturedOrderId = orderId
        cardRechargeStates[id] = state
    }

    func tryBeginCardWechatHandoff(_ plan: CardRechargeLaunchPlan) -> Bool {
        let id = ObjectIdentifier(plan)
        var state = cardRechargeStates[id] ?? CardRechargeRuntimeState()
        guard !state.handedToWechat, !state.settled else { return false }
        state.handedToWechat = true
        cardRechargeStates[id] = state
        return true
    }

    func rollbackCardWechatHandoff(_ plan: CardRechargeLaunchPlan) {
        let id = ObjectIdentifier(plan)
        var state = cardRechargeStates[id] ?? CardRechargeRuntimeState()
        guard !state.settled else { return }
        state.handedToWechat = false
        cardRechargeStates[id] = state
    }

    func settleCardRecharge(_ plan: CardRechargeLaunchPlan) -> (Bool, String?) {
        let id = ObjectIdentifier(plan)
        var state = cardRechargeStates[id] ?? CardRechargeRuntimeState()
        guard !state.settled else { return (false, nil) }
        state.settled = true
        cardRechargeStates[id] = state
        return (true, state.capturedOrderId)
    }

    func pruneCardLaunchPlans(activeAuth: CardWebAuthPlan?, activeRecharge: CardRechargeLaunchPlan?) {
        let authId = activeAuth.map(ObjectIdentifier.init)
        cardAuthStates = cardAuthStates.filter { $0.key == authId }
        let rechargeId = activeRecharge.map(ObjectIdentifier.init)
        cardRechargeStates = cardRechargeStates.filter { $0.key == rechargeId }
    }

    func cleanupCardSession() {
        cardViewModel.onEvent(event: CardUiEventClosePaymentCode.shared)
        // Always cancel any in-flight StartWebAuth job, even before webAuthPlan is emitted.
        if let activeAuth = cardViewModel.webAuthPlan.value {
            markCardAuthPlanSettled(activeAuth)
        }
        cardViewModel.onEvent(event: CardUiEventCancelWebAuth.shared)
        if let activePlan = cardViewModel.rechargeLaunchPlan.value {
            let (didSettle, capturedOrderId) = settleCardRecharge(activePlan)
            if didSettle {
                cardViewModel.onEvent(event: CardUiEventOnRechargeReturned(kind: activePlan.kind, capturedOrderId: capturedOrderId))
            }
        }
    }

    func setFeedbackForegroundActive(_ active: Bool) {
        feedbackNetworkMonitor?.setForegroundActive(active)
    }

    func shutdown() {
        pendingHighlightTask?.cancel()
        pendingHighlightTask = nil
        feedbackNetworkMonitor?.stop()
        feedbackNetworkMonitor = nil
        AppViewModelLifetime.shared.clear(model: campusAuthViewModel)
        AppViewModelLifetime.shared.clear(model: _academicViewModel)
        AppViewModelLifetime.shared.clear(model: emptyClassroomViewModel)
        AppViewModelLifetime.shared.clear(model: portalViewModel)
        AppViewModelLifetime.shared.clear(model: campusHubViewModel)
        AppViewModelLifetime.shared.clear(model: appUxPreferencesViewModel)
        AppViewModelLifetime.shared.clear(model: volunteerViewModel)
        AppViewModelLifetime.shared.clear(model: mailViewModel)
        AppViewModelLifetime.shared.clear(model: pangguaiViewModel)
        AppViewModelLifetime.shared.clear(model: quzhiViewModel)
        AppViewModelLifetime.shared.clear(model: bathViewModel)
        AppViewModelLifetime.shared.clear(model: busViewModel)
        AppViewModelLifetime.shared.clear(model: parcelViewModel)
        AppViewModelLifetime.shared.clear(model: cardViewModel)
        AppViewModelLifetime.shared.clear(model: feedbackViewModel)
        container.close()
    }

    private func focusHighlightedGradeWhenReady(recordKey: String?) {
        pendingHighlightTask?.cancel()
        let vm = academicViewModel
        pendingHighlightTask = Task { @MainActor in
            let deadline = Date().addingTimeInterval(4.0)
            while !Task.isCancelled && Date() < deadline {
                if case .content(let content) = onEnum(of: vm.state.value),
                   content.gradesState.gradeWatch.ready {
                    vm.onEvent(event: AcademicUiEventFocusHighlightedGrade(recordKey: recordKey))
                    return
                }
                try? await Task.sleep(for: .milliseconds(100))
            }
        }
    }
}

#if DEBUG && targetEnvironment(simulator)
private final class TestNetworkSignalProvider: PlatformNetworkSignalProvider {
    func currentSignal() -> NetworkSignal {
        NetworkSignal(hasActiveVpnTransport: false, hasSystemProxy: false, isMetered: false)
    }
}

extension UjsSession {
    static func uiTestSession(tabs: [RootTabRegistration] = RootTabRegistration.all) -> UjsSession {
        // Repository startup refreshes must never overwrite the two preview models.
        let session = UjsSession(dependencies: PlatformDependencies(
            cache: NamespacedCacheStore(driver: DatabaseDriverFactory().createDriver()),
            secureStorage: InMemorySecureStorage(),
            networkSignalProvider: TestNetworkSignalProvider(),
            bleClient: StubBleClient(initial: BleStateReady.shared),
            waterGateway: nil
        ), useFixtures: true, tabs: tabs)
        session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .content))
        session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventDebugSetState(preset: .content))
        session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .content))
        return session
    }
}
#endif
