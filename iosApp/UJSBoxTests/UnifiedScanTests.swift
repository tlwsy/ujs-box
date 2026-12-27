import XCTest
@preconcurrency import UJSBoxShared
@testable import UJSBox

@MainActor
final class UnifiedScanTests: XCTestCase {
    func testScanDeepLinkOpensUnifiedScannerAndOtherDeepLinksCloseIt() throws {
        let session = UjsSession.uiTestSession()
        defer { session.shutdown() }

        XCTAssertFalse(session.showUnifiedScanner)
        session.handleDeepLink(try XCTUnwrap(URL(string: "ujsbox://scan")))
        XCTAssertTrue(session.showUnifiedScanner)

        session.handleDeepLink(try XCTUnwrap(URL(string: "ujsbox://services")))
        XCTAssertFalse(session.showUnifiedScanner)
    }

    func testScanCoordinatorDispatchesKnownAndUnknownRoutes() {
        let session = UjsSession.uiTestSession()
        defer { session.shutdown() }

        var presented: ScanPresentation?
        var handoff: ScanExternalHandoffTarget?

        // Pangguai sticker -> navigates to Laundry
        ScanCoordinator.dispatch(
            rawContent: "https://h5.qiekj.com/skip?NQT=11111111-2222-3333-4444-555555555555",
            session: session,
            onPresent: { presented = $0 },
            externalLauncher: { handoff = $0 }
        )
        XCTAssertEqual(session.visibleService, .laundry)
        XCTAssertNil(presented)
        XCTAssertNil(handoff)

        // Quzhi water -> navigates to Water
        ScanCoordinator.dispatch(
            rawContent: "KLCXKJ-Water,M,A1B2C3D4E5F6",
            session: session,
            onPresent: { presented = $0 },
            externalLauncher: { handoff = $0 }
        )
        XCTAssertEqual(session.visibleService, .water)
        XCTAssertNil(presented)
        XCTAssertNil(handoff)

        // Quzhi bath -> navigates to Bath
        ScanCoordinator.dispatch(
            rawContent: "https://qzhq.china-qzxy.cn/bath/123",
            session: session,
            onPresent: { presented = $0 },
            externalLauncher: { handoff = $0 }
        )
        XCTAssertEqual(session.visibleService, .bath)
        XCTAssertNil(presented)

        // Bike QR -> silent third-party handoff with no UI presentation
        ScanCoordinator.dispatch(
            rawContent: "http://www.mobike.com/download/app.html?b=0123456789_1",
            session: session,
            onPresent: { presented = $0 },
            externalLauncher: { handoff = $0 }
        )
        XCTAssertNil(presented)
        XCTAssertEqual(handoff?.universalUrl, "https://www.mobike.com/download/app.html?b=0123456789_1")
        XCTAssertFalse(handoff?.appLaunchUris.isEmpty ?? true)

        // Unknown safe URL -> presents unknown HTTP URL item
        ScanCoordinator.dispatch(
            rawContent: "https://www.ujs.edu.cn/",
            session: session,
            onPresent: { presented = $0 },
            externalLauncher: { handoff = $0 }
        )
        if case .unknown(let item) = presented {
            XCTAssertTrue(item.isHttpUrl)
            XCTAssertEqual(item.safeUrl, "https://www.ujs.edu.cn/")
        } else {
            XCTFail("Expected unknown HTTP URL presentation")
        }

        // Unknown dangerous scheme -> downgraded to plain text without safeUrl
        ScanCoordinator.dispatch(
            rawContent: "javascript:alert(1)",
            session: session,
            onPresent: { presented = $0 },
            externalLauncher: { handoff = $0 }
        )
        if case .unknown(let item) = presented {
            XCTAssertFalse(item.isHttpUrl)
            XCTAssertNil(item.safeUrl)
        } else {
            XCTFail("Expected unknown plain text presentation")
        }
    }
}
