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
        XCTAssertTrue(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: "https://webvpn.ujs.edu.cn/m/portal",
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

        let encGateway = "77726476706e69737468656265737421e7f2438a373e2645741bc7a99c406d3610"
        let wrappedTicketCallback = "https://webvpn.ujs.edu.cn/https/\(encGateway)/login?cas_login=true&ticket=ST-1"
        XCTAssertTrue(client.isAllowedWebLoginUrl(url: wrappedTicketCallback, viaWebVpn: true))
        XCTAssertFalse(client.isAllowedWebLoginUrl(url: wrappedTicketCallback, viaWebVpn: false))
        XCTAssertEqual(
            client.unwrapWebVpnLoginCallbackUrl(url: wrappedTicketCallback, viaWebVpn: true),
            ticketCallback
        )
        XCTAssertNil(client.unwrapWebVpnLoginCallbackUrl(url: wrappedTicketCallback, viaWebVpn: false))
        XCTAssertNil(
            client.unwrapWebVpnLoginCallbackUrl(
                url: "https://webvpn.ujs.edu.cn/https/\(encGateway)/arbitrary",
                viaWebVpn: true
            )
        )

        let tokenLoginCallback = "https://webvpn.ujs.edu.cn/wengine-vpn-token-login?token=11111111-2222-3333-4444-555555555555"
        XCTAssertTrue(client.isAllowedWebLoginUrl(url: tokenLoginCallback, viaWebVpn: true))
        XCTAssertFalse(client.isAllowedWebLoginUrl(url: tokenLoginCallback, viaWebVpn: false))
        XCTAssertFalse(
            client.isAllowedWebLoginUrl(
                url: "https://webvpn.ujs.edu.cn/wengine-vpn-token-login?token=abc&redirect=https://graph.qq.com/",
                viaWebVpn: true
            )
        )
        XCTAssertTrue(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: tokenLoginCallback,
                viaWebVpn: true,
                syncedCookies: [ticketCookie],
                campusSessionClient: client
            )
        )
        XCTAssertFalse(
            CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                landedUrl: "https://webvpn.ujs.edu.cn/wengine-vpn-token-login",
                viaWebVpn: true,
                syncedCookies: [ticketCookie],
                campusSessionClient: client
            )
        )

        let submittedGate = CampusAuthWebPolicy.SubmitGate()
        XCTAssertTrue(submittedGate.tryBeginSubmit())
        XCTAssertFalse(submittedGate.tryBeginSubmit())

        XCTAssertTrue(CampusAuthWebPolicy.isIgnorableNoopScriptUrl("javascript:void(0)"))
        XCTAssertTrue(CampusAuthWebPolicy.isIgnorableNoopScriptUrl("javascript:void(0);"))
        XCTAssertTrue(CampusAuthWebPolicy.isIgnorableNoopScriptUrl("javascript:;"))
        XCTAssertFalse(CampusAuthWebPolicy.isIgnorableNoopScriptUrl("javascript:alert(1)"))

        XCTAssertTrue(
            CampusAuthWebPolicy.shouldRedirectNewWindowToMainFrame(
                url: gatewayEntry,
                method: "GET",
                viaWebVpn: true,
                campusSessionClient: client
            )
        )
        XCTAssertFalse(
            CampusAuthWebPolicy.shouldRedirectNewWindowToMainFrame(
                url: gatewayEntry,
                method: "POST",
                viaWebVpn: true,
                campusSessionClient: client
            )
        )
        XCTAssertFalse(
            CampusAuthWebPolicy.shouldRedirectNewWindowToMainFrame(
                url: "https://graph.qq.com/oauth2.0/authorize",
                method: "GET",
                viaWebVpn: true,
                campusSessionClient: client
            )
        )

        var phase: WebLoginNavigationPhase = .openPage
        phase = CampusAuthWebPolicy.nextNavigationPhase(
            current: phase,
            url: "https://webvpn.ujs.edu.cn/https/77726476706e69737468656265737421e0f6528f69256243300d8db9d6562d/cas/login",
            method: "GET",
            frameKind: .mainFrame,
            isFinishedLoad: true
        )
        XCTAssertEqual(phase, .sliderCaptcha)
        phase = CampusAuthWebPolicy.nextNavigationPhase(
            current: phase,
            url: "https://webvpn.ujs.edu.cn/https/77726476706e69737468656265737421e0f6528f69256243300d8db9d6562d/cas/login",
            method: "POST",
            frameKind: .mainFrame,
            isFinishedLoad: false
        )
        XCTAssertEqual(phase, .submitLogin)
        phase = CampusAuthWebPolicy.nextNavigationPhase(
            current: phase,
            url: "\(gatewayEntry)&ticket=ST-1",
            method: "GET",
            frameKind: .mainFrame,
            isFinishedLoad: false
        )
        XCTAssertEqual(phase, .postLoginCallback)

        let logStore = DiagnosticLogStore(maxEntries: 20)
        let record = CampusWebLoginDiagnostics.shared.recordBlockedNavigation(
            diagnostics: logStore,
            platform: "iOS",
            viaWebVpn: true,
            frameKind: .newWindow,
            method: "GET",
            phase: .sliderCaptcha,
            rawUrl: "https://graph.qq.com/oauth2.0/authorize?ticket=ST-secret-value&username=2026123456",
            callbackSource: "action"
        )
        let exported = logStore.exportText()
        XCTAssertTrue(record.contains("frame=NEW_WINDOW"))
        XCTAssertTrue(exported.contains("host=graph.qq.com"))
        XCTAssertFalse(exported.contains("ST-secret-value"))
        XCTAssertFalse(exported.contains("2026123456"))
        XCTAssertFalse(exported.contains("[REDACTED]"))
        XCTAssertTrue(
            CampusWebLoginDiagnostics.shared.blockedUserNotice(
                rawUrl: "https://graph.qq.com/oauth2.0/authorize"
            ).contains("QQ")
        )
    }
}
