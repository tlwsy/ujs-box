import SwiftUI
import XCTest
@testable import UJSBox
@preconcurrency import UJSBoxShared

@MainActor
final class StateViewsSnapshotTests: XCTestCase {
    func testLoadingStateSnapshot() {
        SnapshotTestHelper.assertSnapshot(
            UjsLoadingSkeletonView(count: 3),
            named: "ios_state_loading",
            in: self
        )
    }

    func testEmptyStateSnapshot() {
        SnapshotTestHelper.assertSnapshot(
            UjsEmptyStateView(
                systemImage: "calendar",
                title: "本周无课",
                description: "当前教学周没有安排课程，可以切换周次或手动添加事项。",
                actionTitle: "刷新课表",
                onAction: {}
            ),
            named: "ios_state_empty",
            in: self
        )
    }

    func testErrorStateSnapshot() {
        SnapshotTestHelper.assertSnapshot(
            UjsErrorStateView(
                error: DomainErrorNetworkUnavailable.shared,
                onRetry: {}
            ),
            named: "ios_state_error",
            in: self
        )
    }

    func testContentStateSnapshot() {
        let model = AcademicViewModel()
        model.onEvent(event: AcademicUiEventDebugSetState(preset: .content))
        model.onEvent(event: AcademicUiEventSelectTab(tab: .grades))
        guard case .content(let content) = onEnum(of: model.state.value) else {
            return XCTFail("Missing sample grade book")
        }
        let grades = content.gradesState
        XCTAssertGreaterThan(grades.totalAllGradesCount, 0)
        SnapshotTestHelper.assertSnapshot(
            GradesGpaOverviewCardView(
                scopeLabel: grades.selectedScopeLabel,
                summary: grades.autoSummary,
                attemptPolicy: grades.attemptPolicy,
                auditSource: grades.auditSource,
                isCustomGpaMode: grades.isCustomGpaMode,
                onOpenControls: {},
                onToggleCustomMode: {}
            ),
            named: "ios_state_content",
            in: self
        )
    }

    func testVpnConflictStateSnapshot() {
        SnapshotTestHelper.assertSnapshot(
            UjsVpnConflictStateView(
                error: DomainErrorVpnConflict(userMessage: "校园网或 VPN 可能冲突", canIgnore: true),
                onRetry: {},
                onIgnoreAndContinue: {}
            ),
            named: "ios_state_vpn_conflict",
            in: self
        )
    }

    func testMaintenanceStateSnapshot() {
        SnapshotTestHelper.assertSnapshot(
            UjsMaintenanceStateView(
                notice: MaintenanceNotice(
                    title: "洗衣服务维护中",
                    message: "第三方接口临时升级，请先通过官方小程序办理。",
                    originalServiceUrl: "https://h5.qiekj.com"
                )
            ),
            named: "ios_state_maintenance",
            in: self
        )
    }
}
