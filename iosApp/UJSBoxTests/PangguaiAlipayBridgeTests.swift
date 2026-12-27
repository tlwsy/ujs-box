import UIKit
import XCTest
@preconcurrency import UJSBoxShared
@testable import UJSBox

final class PangguaiAlipayBridgeTests: XCTestCase {
    func testBridgeFactoriesCanBeConstructedOffMainThreadWithoutActorTrap() {
        let expectation = expectation(description: "off-main factory creation")
        DispatchQueue.global(qos: .userInitiated).async {
            let authority = PangguaiLocationAuthorizer.makeAuthority()
            let cashier = PangguaiAlipayBridge.makeCashier()
            XCTAssertNotNil(authority)
            XCTAssertNotNil(cashier)
            expectation.fulfill()
        }
        wait(for: [expectation], timeout: 5.0)
    }

    @MainActor
    func testAppDelegateProvidesWindowAndFiltersNonSafepayUrls() throws {
        let delegate = UjsAppDelegate()
        let fallback = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 640))
        delegate.window = fallback
        XCTAssertNotNil(delegate.window)

        let ignored = try XCTUnwrap(URL(string: "ujsbox://laundry"))
        XCTAssertFalse(delegate.application(UIApplication.shared, open: ignored, options: [:]))
    }

    @MainActor
    func testCrashReportSanitizerAndFormatterProduceSafeGitHubIssueUrl() throws {
        let report = CrashReport.companion.sanitized(
            id: "ios-sig-018b-cdef-1234-a1b2",
            timestampEpochMillis: 1_700_000_000_000,
            platform: "iOS",
            appVersion: "0.1.0 (1)",
            osVersion: "26.0.0",
            source: "signal",
            title: "SIGTRAP",
            summary: "token=secret123456789 crash",
            stackTrace: "0 UJSBox 0x0000000104a2b3c0 PangguaiAlipayBridge + 12\nbiz_content=sensitive",
            breadcrumbs: "1700000000000 [INFO] PangguaiIOS alipay_pay_invoke\nphone=13800138000",
            acknowledged: false
        )

        let markdown = UjsCrashReporter.shared.markdown(for: report)
        XCTAssertTrue(markdown.contains("SIGTRAP"))
        XCTAssertTrue(markdown.contains("0x0000000104a2b3c0"))
        XCTAssertFalse(markdown.contains("secret123456789"))
        XCTAssertFalse(markdown.contains("13800138000"))
        XCTAssertFalse(markdown.contains("biz_content"))

        let issueURL = try XCTUnwrap(UjsCrashReporter.shared.githubIssueURL(for: report))
        XCTAssertEqual(issueURL.host, "github.com")
        XCTAssertTrue(issueURL.absoluteString.count <= 3800)
        XCTAssertFalse(issueURL.absoluteString.contains("secret123456789"))
    }
}
