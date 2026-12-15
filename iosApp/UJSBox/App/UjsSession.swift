import Foundation
import Observation
import UserNotifications
@preconcurrency import UJSBoxShared

@MainActor
@Observable
final class UjsSession {
    enum AppTab: Hashable {
        case academic
        case portal
        case life
        case bus
    }

    var selectedTab: AppTab = .academic

    let container: AppContainer
    let campusAuthViewModel: CampusAuthViewModel
    let academicViewModel: AcademicViewModel
    let portalViewModel: PortalViewModel
    let pangguaiViewModel: PangguaiViewModel
    let pangguaiNotifications = PangguaiNotifications()
    let academicNotifications = AcademicNotifications()
    let liveActivities = LiveActivityCoordinator()
    let quzhiViewModel: QuzhiViewModel
    let busViewModel: BusViewModel
    @ObservationIgnored private var notificationDelegate: UjsNotificationCenterDelegate?

    init() {
        let dependencies = PlatformDependencies(
            database: DatabaseDriverFactory(),
            network: NetworkPlatformContext()
        )
        let appContainer = AppContainer(platformDependencies: dependencies)
        self.container = appContainer
        self.campusAuthViewModel = appContainer.makeCampusAuthViewModel()
        self.academicViewModel = appContainer.makeAcademicViewModel()
        self.portalViewModel = appContainer.makePortalViewModel()
        self.pangguaiViewModel = appContainer.makePangguaiViewModel()
        self.quzhiViewModel = appContainer.makeQuzhiViewModel()
        self.busViewModel = appContainer.makeBusViewModel()

        let delegate = UjsNotificationCenterDelegate { [weak self] url in
            self?.handleDeepLink(url)
        }
        self.notificationDelegate = delegate
        UNUserNotificationCenter.current().delegate = delegate
    }

    func handleDeepLink(_ url: URL) {
        guard url.scheme?.lowercased() == "ujsbox" else { return }
        switch url.host?.lowercased() {
        case "water", "life":
            selectedTab = .life
        case "bus":
            selectedTab = .bus
        case "portal":
            selectedTab = .portal
        case "academic", "schedule":
            selectedTab = .academic
        default:
            break
        }
    }

    func shutdown() {
        container.close()
    }
}
