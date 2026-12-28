import WebKit
import XCTest
@preconcurrency import UJSBoxShared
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

    func testWebLoginPolicySanitizeAndAutoSubmitFollowsSharedContract() {
        let session = UjsSession.uiTestSession()
        defer { session.shutdown() }
        let client = session.container.campusSessionClient

        let gatewayEntry = "https://webvpn.ujs.edu.cn/login?cas_login=true"
        let gatewayRoot = CampusAuthWebPolicy.webVpnGatewayRootUrl
        let ticketCallback = "\(gatewayEntry)&ticket=ST-1"
        let directLogin = "https://pass.ujs.edu.cn/cas/login"

        XCTAssertEqual(
            CampusAuthWebPolicy.sanitizeLandingUrl(
                gatewayRoot,
                fallbackLoginUrl: gatewayEntry,
                viaWebVpn: true,
                campusSessionClient: client
            ),
            gatewayRoot
        )
        XCTAssertEqual(
            CampusAuthWebPolicy.sanitizeLandingUrl(
                "https://graph.qq.com/oauth2.0/authorize",
                fallbackLoginUrl: gatewayEntry,
                viaWebVpn: true,
                campusSessionClient: client
            ),
            gatewayEntry
        )
        XCTAssertEqual(
            CampusAuthWebPolicy.sanitizeLandingUrl(
                gatewayRoot,
                fallbackLoginUrl: directLogin,
                viaWebVpn: false,
                campusSessionClient: client
            ),
            directLogin
        )

        let ticketCookie = SyncedWebCookie(
            name: CampusAuthWebPolicy.webVpnTicketCookieName,
            value: "fixture",
            domain: "webvpn.ujs.edu.cn",
            path: "/",
            secure: true,
            httpOnly: true
        )
        let wrongCaseTicket = SyncedWebCookie(
            name: CampusAuthWebPolicy.webVpnTicketCookieName.uppercased(),
            value: "fixture",
            domain: "webvpn.ujs.edu.cn",
            path: "/",
            secure: true,
            httpOnly: true
        )
        let wrongPathTicket = SyncedWebCookie(
            name: CampusAuthWebPolicy.webVpnTicketCookieName,
            value: "fixture",
            domain: "webvpn.ujs.edu.cn",
            path: "/login",
            secure: true,
            httpOnly: true
        )
        let blankTicket = SyncedWebCookie(
            name: CampusAuthWebPolicy.webVpnTicketCookieName,
            value: "   ",
            domain: "webvpn.ujs.edu.cn",
            path: "/",
            secure: true,
            httpOnly: true
        )
        let ordinaryCookie = SyncedWebCookie(
            name: "show_vpn",
            value: "1",
            domain: "webvpn.ujs.edu.cn",
            path: "/",
            secure: true,
            httpOnly: false
        )

        XCTAssertTrue(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: gatewayRoot,
                viaWebVpn: true,
                syncedCookies: [ticketCookie],
                campusSessionClient: client
            )
        )
        XCTAssertFalse(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: gatewayRoot,
                viaWebVpn: true,
                syncedCookies: [wrongCaseTicket],
                campusSessionClient: client
            )
        )
        XCTAssertFalse(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: gatewayRoot,
                viaWebVpn: true,
                syncedCookies: [wrongPathTicket],
                campusSessionClient: client
            )
        )
        XCTAssertFalse(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: gatewayRoot,
                viaWebVpn: true,
                syncedCookies: [blankTicket],
                campusSessionClient: client
            )
        )
        XCTAssertFalse(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: gatewayRoot,
                viaWebVpn: true,
                syncedCookies: [ordinaryCookie],
                campusSessionClient: client
            )
        )
        XCTAssertNil(
            CampusAuthWebPolicy.validatedManualSyncUrl(
                nil,
                viaWebVpn: true,
                campusSessionClient: client
            )
        )
        XCTAssertNil(
            CampusAuthWebPolicy.validatedManualSyncUrl(
                "https://graph.qq.com/oauth2.0/authorize",
                viaWebVpn: true,
                campusSessionClient: client
            )
        )
        XCTAssertEqual(
            CampusAuthWebPolicy.validatedManualSyncUrl(
                gatewayRoot,
                viaWebVpn: true,
                campusSessionClient: client
            ),
            gatewayRoot
        )
        XCTAssertFalse(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: ticketCallback,
                viaWebVpn: true,
                syncedCookies: [ticketCookie],
                campusSessionClient: client
            )
        )
        XCTAssertFalse(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: "https://webvpn.ujs.edu.cn/login",
                viaWebVpn: true,
                syncedCookies: [ticketCookie],
                campusSessionClient: client
            )
        )

        let castgc = SyncedWebCookie(
            name: "CASTGC",
            value: "fixture",
            domain: "pass.ujs.edu.cn",
            path: "/cas",
            secure: true,
            httpOnly: true
        )
        XCTAssertTrue(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: "http://ehall.ujs.edu.cn/new/index.html",
                viaWebVpn: false,
                syncedCookies: [castgc],
                campusSessionClient: client
            )
        )
        XCTAssertFalse(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: directLogin,
                viaWebVpn: false,
                syncedCookies: [castgc],
                campusSessionClient: client
            )
        )

        let cancelledGate = CampusAuthWebPolicy.SubmitGate()
        cancelledGate.closeForCancel()
        XCTAssertTrue(cancelledGate.isClosed)
        XCTAssertFalse(cancelledGate.tryBeginSubmit())

        let submittedGate = CampusAuthWebPolicy.SubmitGate()
        XCTAssertTrue(submittedGate.tryBeginSubmit())
        XCTAssertFalse(submittedGate.tryBeginSubmit())
    }
}
