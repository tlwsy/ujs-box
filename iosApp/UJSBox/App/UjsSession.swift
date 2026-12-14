import Foundation
import Observation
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
    let liveActivities = LiveActivityCoordinator()
    let quzhiViewModel: QuzhiViewModel
    let busViewModel: BusViewModel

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
