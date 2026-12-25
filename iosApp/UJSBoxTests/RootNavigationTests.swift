import SwiftUI
import XCTest
@testable import UJSBox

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
}
