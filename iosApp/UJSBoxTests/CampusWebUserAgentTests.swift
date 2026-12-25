import WebKit
import XCTest
@testable import UJSBox

@MainActor
final class CampusWebUserAgentTests: XCTestCase {
    func testPhoneSafariApplicationNameIncludesVersionMobileAndSafari() {
        let os18 = OperatingSystemVersion(majorVersion: 18, minorVersion: 5, patchVersion: 0)
        XCTAssertEqual(
            CampusAuthWebPolicy.safariApplicationNameForUserAgent(osVersion: os18, isPad: false),
            "Version/18.5 Mobile/15E148 Safari/604.1"
        )

        let os26 = OperatingSystemVersion(majorVersion: 26, minorVersion: 0, patchVersion: 0)
        XCTAssertEqual(
            CampusAuthWebPolicy.safariApplicationNameForUserAgent(osVersion: os26, isPad: false),
            "Version/26.0 Mobile/15E148 Safari/604.1"
        )
    }

    func testPadSafariApplicationNameOmitsMobileToken() {
        let os18 = OperatingSystemVersion(majorVersion: 18, minorVersion: 4, patchVersion: 1)
        XCTAssertEqual(
            CampusAuthWebPolicy.safariApplicationNameForUserAgent(osVersion: os18, isPad: true),
            "Version/18.4 Safari/605.1.15"
        )
    }

    func testFloorClampsUnexpectedLowVersions() {
        let invalid = OperatingSystemVersion(majorVersion: 0, minorVersion: -1, patchVersion: 0)
        XCTAssertEqual(
            CampusAuthWebPolicy.safariApplicationNameForUserAgent(osVersion: invalid, isPad: false),
            "Version/17.0 Mobile/15E148 Safari/604.1"
        )
    }

    func testWKWebViewNavigatorUserAgentPassesEhallSafariDetection() async throws {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        CampusAuthWebPolicy.applySafariCompatibleUserAgent(to: config)

        let appName = try XCTUnwrap(config.applicationNameForUserAgent)
        XCTAssertTrue(appName.contains("Version/"))
        XCTAssertTrue(appName.contains("Safari/"))
        XCTAssertFalse(appName.contains("Chrome"))

        let webView = WKWebView(frame: .zero, configuration: config)
        let evaluated = try await webView.evaluateJavaScript("navigator.userAgent")
        let ua = try XCTUnwrap(evaluated as? String)
        XCTAssertTrue(ua.contains("Safari"), "Expected Safari marker in UA: \(ua)")
        XCTAssertFalse(ua.contains("Chrome"), "Unexpected Chrome marker in iOS UA: \(ua)")
        XCTAssertNotNil(
            ua.lowercased().range(of: #"version/[\d.]+.*safari"#, options: .regularExpression),
            "Expected ehall getBroswer() Safari regex to match UA: \(ua)"
        )
    }
}
