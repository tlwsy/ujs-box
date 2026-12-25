import SwiftUI
import UIKit
import XCTest
@testable import UJSBox

@MainActor
private final class CustomTabRenderProbe {
    var openCount = 0
    var didRender = false
}

private struct CustomTabProbeView: View {
    let probe: CustomTabRenderProbe

    var body: some View {
        Text("新增入口")
            .onAppear {
                probe.didRender = true
            }
    }
}

@MainActor
final class RootNavigationTests: XCTestCase {
    func testAdditionalTabHasOneRegistration() {
        let extra = RootTabRegistration(id: .init(key: "sample"), title: "示例", symbol: "star") { _ in
            AnyView(Text("新增入口"))
        }
        let tabs = RootTabRegistration.all + [extra]
        let hosts = tabs.flatMap { [$0.id.key] + $0.aliases }
        XCTAssertEqual(Set(hosts).count, hosts.count)
        XCTAssertEqual(RootTabRegistration.resolve(host: "sample", in: tabs), extra.id)
    }

    func testDeepLinksPreserveIndependentStacksAndNeverRequestScanning() throws {
        let session = UjsSession.uiTestSession()
        defer { session.shutdown() }
        session.paths[.today] = [.bus]
        for host in ["mail", "volunteer", "water", "bath", "life", "laundry", "parcel", "card", "bus", "study"] {
            let url = try XCTUnwrap(URL(string: "ujsbox://\(host)"))
            session.requestedScanner = .water
            session.handleDeepLink(url)
            session.handleDeepLink(url)
            XCTAssertEqual(session.selectedTab, .services)
            XCTAssertEqual(session.paths[.services]?.map(\.rawValue), [host == "life" ? "water" : host])
            XCTAssertEqual(session.paths[.today], [.bus])
            XCTAssertNil(session.requestedScanner)
        }
        let roots: [(String, UjsSession.AppTab)] = [
            ("services", .services), ("portal", .services),
            ("academic", .academic), ("schedule", .academic), ("me", .me), ("today", .today)
        ]
        for (host, tab) in roots {
            session.paths[tab] = [.laundry]
            session.handleDeepLink(try XCTUnwrap(URL(string: "ujsbox://\(host)")))
            XCTAssertEqual(session.selectedTab, tab)
            XCTAssertEqual(session.paths[tab], [])
        }
        session.handleDeepLink(try XCTUnwrap(URL(string: "ujsbox://web")))
        session.handleDeepLink(try XCTUnwrap(URL(string: "https://laundry")))
        XCTAssertEqual(session.selectedTab, .today)
        XCTAssertNil(session.visibleService)
    }

    func testRootTabViewMountsInjectedCustomTabAndAlignsSessionRouting() throws {
        let session = UjsSession.uiTestSession()
        defer { session.shutdown() }

        let extraId = UjsSession.AppTab(key: "sample")
        let probe = CustomTabRenderProbe()
        let extra = RootTabRegistration(
            id: extraId,
            title: "示例",
            symbol: "star",
            aliases: ["sample-alias"],
            onOpen: { _, _ in probe.openCount += 1 }
        ) { _ in
            AnyView(CustomTabProbeView(probe: probe))
        }
        let tabs = RootTabRegistration.all + [extra]

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previous = scene.keyWindow
        let window = UIWindow(windowScene: scene)
        let controller = UIHostingController(rootView: RootTabView(tabs: tabs).environment(session))
        window.rootViewController = controller
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previous?.makeKey()
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }

        window.layoutIfNeeded()
        let syncDeadline = Date().addingTimeInterval(2.0)
        while session.registeredTabs.map(\.id) != tabs.map(\.id) && Date() < syncDeadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }

        XCTAssertEqual(session.registeredTabs.map(\.id), tabs.map(\.id))

        session.handleDeepLink(try XCTUnwrap(URL(string: "ujsbox://sample-alias")))
        window.layoutIfNeeded()

        let deadline = Date().addingTimeInterval(2.0)
        while !probe.didRender && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }

        XCTAssertEqual(session.selectedTab, extraId)
        XCTAssertEqual(probe.openCount, 1)
        XCTAssertTrue(probe.didRender)
    }

    func testSessionWithCustomTabsResolvesInjectedHostsAndIgnoresMissingServicesTab() throws {
        let customId = UjsSession.AppTab(key: "custom")
        let probe = CustomTabRenderProbe()
        let customTab = RootTabRegistration(
            id: customId,
            title: "自定义",
            symbol: "sparkles",
            aliases: ["custom-home"],
            onOpen: { _, _ in probe.openCount += 1 }
        ) { _ in
            AnyView(CustomTabProbeView(probe: probe))
        }

        let session = UjsSession.uiTestSession(tabs: [customTab])
        defer { session.shutdown() }

        XCTAssertEqual(session.selectedTab, customId)

        session.handleDeepLink(try XCTUnwrap(URL(string: "ujsbox://laundry")))
        XCTAssertEqual(session.selectedTab, customId)
        XCTAssertNil(session.visibleService)

        session.handleDeepLink(try XCTUnwrap(URL(string: "ujsbox://custom-home")))
        XCTAssertEqual(session.selectedTab, customId)
        XCTAssertEqual(probe.openCount, 1)
    }
}
