import SwiftUI
import XCTest
@testable import UJSBox
@preconcurrency import UJSBoxShared

@MainActor
final class DashboardEditSnapshotTests: XCTestCase {
    func testDashboardEditModeSnapshot() {
        let session = UjsSession.uiTestSession()
        defer {
            session.campusHubViewModel.resetDashboardPreferences()
            session.shutdown()
        }

        session.campusHubViewModel.resetDashboardPreferences()
        session.campusHubViewModel.setCardVisible(key: "mail", visible: false)
        let hub = session.campusHubViewModel.state.value

        let view = NavigationStack {
            DashboardEditorView(
                hub: hub,
                hasPinnedDeviceActivity: false,
                onAddShortcut: { _ in },
                onRemoveShortcut: { _ in },
                onReorderShortcuts: { _ in },
                onToggleCard: { _ in },
                onReorderCards: { _ in },
                onSetCardDensity: { _, _ in },
                onReset: {}
            )
            .navigationTitle("今日首页自定义")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {}
                }
            }
        }

        SnapshotTestHelper.assertSnapshot(
            view,
            named: "ios_dashboard_edit_mode",
            in: self
        )
    }

    func testCampusHubPreferencesBridgeSupportsReorderingShortcutsCardsAndDensity() {
        let session = UjsSession.uiTestSession()
        defer { session.shutdown() }
        let vm = session.campusHubViewModel

        vm.removeShortcut(key: "water")
        vm.addShortcut(key: "card")
        vm.reorderShortcuts(orderedKeys: ["card", "bus", "mail", "volunteer"])
        vm.toggleCard(key: "bus")
        vm.reorderCards(orderedKeys: ["volunteer", "academic"])
        vm.setCardDensity(key: "academic", density: .detailed)

        let state = vm.state.value
        XCTAssertEqual(state.shortcuts.map(\.key), ["card", "bus", "mail", "volunteer"])
        XCTAssertEqual(state.pinned.map(\.key), state.shortcuts.map(\.key))
        XCTAssertEqual(state.cards.first?.key, "volunteer")
        XCTAssertEqual(state.cards.first(where: { $0.key == "bus" })?.visible, false)
        XCTAssertEqual(state.cards.first(where: { $0.key == "academic" })?.density, .detailed)

        vm.resetDashboardPreferences()
        let reset = vm.state.value
        XCTAssertEqual(reset.shortcuts.map(\.key), ["water", "bus", "mail", "volunteer"])
        XCTAssertEqual(reset.cards.first?.key, "academic")
        XCTAssertEqual(reset.cards.first(where: { $0.key == "academic" })?.density, .compact)
    }

    func testActiveWaterSessionRemainsPinnedDuringEditMode() {
        let session = UjsSession.uiTestSession()
        defer { session.shutdown() }
        let snapshot = DashboardSnapshot()

        session.quzhiViewModel.onEvent(event: WaterSessionUiEventDebugSetState(preset: .reconciling))
        let deadline = Date().addingTimeInterval(3.0)
        while Date() < deadline {
            snapshot.water = session.quzhiViewModel.state.value
            if snapshot.waterActivity != nil { break }
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }

        XCTAssertNotNil(snapshot.waterActivity)
        XCTAssertEqual(snapshot.waterActivity?.warning, true)
        XCTAssertEqual(snapshot.waterActivity?.title, "未结算 · 待核对")
    }
}
