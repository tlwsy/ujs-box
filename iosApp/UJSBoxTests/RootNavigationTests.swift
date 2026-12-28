import SwiftUI
import UIKit
import XCTest
@preconcurrency import UJSBoxShared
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

    func testAcademicDeepLinksRouteGradesExamsAndReauth() throws {
        let session = UjsSession.uiTestSession()
        defer { session.shutdown() }

        session.handleDeepLink(try XCTUnwrap(URL(string: "ujsbox://academic?tab=exams")))
        XCTAssertEqual(session.selectedTab, .academic)
        if case .content(let content) = onEnum(of: session.academicViewModel.state.value) {
            XCTAssertEqual(content.activeTab, .exams)
        } else {
            XCTFail("Expected academic content state")
        }

        session.handleDeepLink(try XCTUnwrap(URL(string: "ujsbox://academic?tab=grades&highlight=unseen&reauth=1")))
        XCTAssertEqual(session.selectedTab, .academic)
        XCTAssertTrue(session.pendingReauthFromDeepLink)
        if case .content(let content) = onEnum(of: session.academicViewModel.state.value) {
            XCTAssertEqual(content.activeTab, .grades)
        } else {
            XCTFail("Expected academic content state")
        }
    }

    func testCardDeepLinksAndQuickActionsRoutePaycodeAndElectricity() throws {
        let session = UjsSession.uiTestSession()
        defer { session.shutdown() }

        session.handleDeepLink(try XCTUnwrap(URL(string: "ujsbox://card?action=paycode")))
        XCTAssertEqual(session.selectedTab, .services)
        XCTAssertEqual(session.paths[.services], [.card])
        XCTAssertTrue(session.pendingCardPaymentCode)

        session.openQuickAction(.cardElectricity)
        XCTAssertEqual(session.paths[session.selectedTab], [.card])
        XCTAssertFalse(session.pendingCardPaymentCode)

        session.openQuickAction(.settings)
        XCTAssertEqual(session.selectedTab, .me)
    }

    func testExamCountdownWidgetBridgeAutoAdvancesAndFallsBackToHoliday() throws {
        let rawJson = """
        {
          "schemaVersion": 1,
          "generatedAtEpochSeconds": 1797208200,
          "termLabel": "2026-2027 第一学期",
          "weekStatusLabel": "第 16 周",
          "upcomingExams": [
            {
              "examId": "exam-1",
              "courseName": "高等数学",
              "examTimeText": "2026-12-14 08:00-10:00",
              "dateIso": "2026-12-14",
              "startText": "08:00",
              "endText": "10:00",
              "startEpochSeconds": 1797206400,
              "endEpochSeconds": 1797213600,
              "location": "三江楼 101",
              "seatNumber": "05",
              "termLabel": "2026-2027 第一学期",
              "isTimeParsed": true
            },
            {
              "examId": "exam-2",
              "courseName": "大学物理",
              "examTimeText": "2026-12-16 14:00-16:00",
              "dateIso": "2026-12-16",
              "startText": "14:00",
              "endText": "16:00",
              "startEpochSeconds": 1797400800,
              "endEpochSeconds": 1797408000,
              "location": "三山楼 205",
              "seatNumber": "12",
              "termLabel": "2026-2027 第一学期",
              "isTimeParsed": true
            }
          ],
          "unscheduledExamCount": 0,
          "holidayCountdown": {
            "title": "距本学期结束",
            "subtitle": "2027-01-17",
            "targetDateIso": "2027-01-17",
            "daysRemaining": 34
          }
        }
        """
        let data = try XCTUnwrap(rawJson.data(using: .utf8))
        let snapshot = try XCTUnwrap(ExamCountdownWidgetBridge.decodeSnapshot(from: data))

        // During first exam -> ongoing
        let duringFirst = ExamCountdownWidgetBridge.resolve(
            snapshot: snapshot,
            at: Date(timeIntervalSince1970: 1797208200)
        )
        XCTAssertEqual(duringFirst.nextExam?.exam.examId, "exam-1")
        XCTAssertEqual(duringFirst.nextExam?.phase, .ongoing)

        // After first exam finishes -> auto-advances to second exam
        let afterFirst = ExamCountdownWidgetBridge.resolve(
            snapshot: snapshot,
            at: Date(timeIntervalSince1970: 1797214000)
        )
        XCTAssertEqual(afterFirst.nextExam?.exam.examId, "exam-2")
        XCTAssertEqual(afterFirst.nextExam?.phase, .upcoming)

        // After all exams finish -> falls back to holiday countdown
        let afterAll = ExamCountdownWidgetBridge.resolve(
            snapshot: snapshot,
            at: Date(timeIntervalSince1970: 1797500000)
        )
        XCTAssertNil(afterAll.nextExam)
        XCTAssertEqual(afterAll.holidayTitle, "距本学期结束")
        XCTAssertNotNil(afterAll.holidayDaysRemaining)

        // Invalid time range (end <= start) must be rejected on decode
        let invalidTimeJson = rawJson.replacingOccurrences(of: "1797213600", with: "1797206400")
        XCTAssertNil(ExamCountdownWidgetBridge.decodeSnapshot(from: try XCTUnwrap(invalidTimeJson.data(using: .utf8))))

        // Negative unscheduledExamCount must be rejected on decode
        let negativeCountJson = rawJson.replacingOccurrences(of: "\"unscheduledExamCount\": 0", with: "\"unscheduledExamCount\": -1")
        XCTAssertNil(ExamCountdownWidgetBridge.decodeSnapshot(from: try XCTUnwrap(negativeCountJson.data(using: .utf8))))
    }
}
