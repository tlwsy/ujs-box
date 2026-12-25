import Foundation
import Observation
import UserNotifications
@preconcurrency import UJSBoxShared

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
        case mail, volunteer, water, laundry, parcel, bus, study
    }

    var selectedTab: AppTab = .today
    var paths: [AppTab: [ServiceRoute]] = [:]
    // Only a direct tap on Today's scanner menu may request camera presentation.
    var requestedScanner: ServiceRoute?
    var visibleService: ServiceRoute? { paths[selectedTab]?.last }

    let container: AppContainer
    let campusAuthViewModel: CampusAuthViewModel
    let academicViewModel: AcademicViewModel
    let emptyClassroomViewModel: EmptyClassroomViewModel
    let portalViewModel: PortalViewModel
    let campusHubViewModel: CampusHubViewModel
    let volunteerViewModel: VolunteerViewModel
    let mailViewModel: MailViewModel
    let pangguaiViewModel: PangguaiViewModel
    let pangguaiNotifications = PangguaiNotifications()
    let academicNotifications = AcademicNotifications()
    let parcelNotifications = ParcelNotifications()
    let liveActivities = LiveActivityCoordinator()
    let quzhiViewModel: QuzhiViewModel
    let busViewModel: BusViewModel
    let parcelViewModel: ParcelViewModel
    @ObservationIgnored private var notificationDelegate: UjsNotificationCenterDelegate?

    convenience init() {
        self.init(dependencies: PlatformDependencies(
            database: DatabaseDriverFactory(),
            network: NetworkPlatformContext(),
            laundrySigner: QiekjRequestSigner.companion.defaultClient(),
            laundryOrderAuthority: PangguaiLocationAuthorizer.makeAuthority(),
            laundryPhoneBrand: "Apple"
        ))
    }

    private init(dependencies: PlatformDependencies, useFixtures: Bool = false) {
        let appContainer = AppContainer(platformDependencies: dependencies)
        self.container = appContainer
        self.campusAuthViewModel = appContainer.makeCampusAuthViewModel()
        self.academicViewModel = useFixtures ? AcademicViewModel() : appContainer.makeAcademicViewModel()
        self.emptyClassroomViewModel = useFixtures ? EmptyClassroomViewModel() : appContainer.makeEmptyClassroomViewModel()
        self.portalViewModel = appContainer.makePortalViewModel()
        self.campusHubViewModel = appContainer.makeCampusHubViewModel()
        self.volunteerViewModel = appContainer.makeVolunteerViewModel()
        self.mailViewModel = appContainer.makeMailViewModel()
        self.pangguaiViewModel = useFixtures
            ? PangguaiViewModel(entry: PangguaiModuleEntry(config: appContainer.remoteConfigStore))
            : appContainer.makePangguaiViewModel()
        self.quzhiViewModel = appContainer.makeQuzhiViewModel()
        self.busViewModel = appContainer.makeBusViewModel()
        self.parcelViewModel = appContainer.makeParcelViewModel()

        if !useFixtures {
            let delegate = UjsNotificationCenterDelegate { [weak self] url in
                self?.handleDeepLink(url)
            }
            self.notificationDelegate = delegate
            UNUserNotificationCenter.current().delegate = delegate
        }
    }

    func handleDeepLink(_ url: URL) {
        guard url.scheme?.lowercased() == "ujsbox", let host = url.host?.lowercased() else { return }
        if host == "safepay" {
            PangguaiAlipayBridge.shared.handleOpenURL(url)
            return
        }
        if let tab = RootTabRegistration.resolve(host: host) {
            open(tab)
        } else if let route = ServiceRoute(rawValue: host == "life" ? "water" : host) {
            if route == .parcel,
               let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
               let tabParam = components.queryItems?.first(where: { $0.name == "tab" })?.value?.lowercased() {
                if tabParam == "identity" {
                    parcelViewModel.onEvent(event: ParcelUiEventSelectTab(tab: .identityCode))
                } else if tabParam == "pickup" {
                    parcelViewModel.onEvent(event: ParcelUiEventSelectTab(tab: .pickupCodes))
                }
            }
            open(.services, route: route)
        }
    }

    func open(_ tab: AppTab, route: ServiceRoute? = nil) {
        // Replace only the target stack. Repeated widget taps must not stack duplicate screens.
        requestedScanner = nil
        portalViewModel.onEvent(event: PortalUiEventDismissLaunchPlan.shared)
        paths[tab] = route.map { [$0] } ?? []
        selectedTab = tab
        RootTabRegistration.all.first { $0.id == tab }?.onOpen(self, route)
    }

    func shutdown() {
        container.close()
    }
}

#if DEBUG && targetEnvironment(simulator)
private final class TestNetworkSignalProvider: PlatformNetworkSignalProvider {
    func currentSignal() -> NetworkSignal {
        NetworkSignal(hasActiveVpnTransport: false, hasSystemProxy: false, isMetered: false)
    }
}

extension UjsSession {
    static func uiTestSession() -> UjsSession {
        // Repository startup refreshes must never overwrite the two preview models.
        let session = UjsSession(dependencies: PlatformDependencies(
            cache: NamespacedCacheStore(driver: DatabaseDriverFactory().createDriver()),
            secureStorage: InMemorySecureStorage(),
            networkSignalProvider: TestNetworkSignalProvider(),
            bleClient: StubBleClient(initial: BleStateReady.shared),
            waterGateway: nil
        ), useFixtures: true)
        session.academicViewModel.onEvent(event: AcademicUiEventDebugSetState(preset: .content))
        session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventDebugSetState(preset: .content))
        session.pangguaiViewModel.onEvent(event: PangguaiUiEventDebugSetState(preset: .content))
        return session
    }
}
#endif
