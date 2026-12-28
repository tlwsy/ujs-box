import Foundation
import UIKit
import WebKit
@preconcurrency import UJSBoxShared

enum CampusAuthWebPolicy {
    static let webVpnGatewayRootUrl = "https://webvpn.ujs.edu.cn/"
    static let webVpnTicketCookieName = "wengine_vpn_ticketwebvpn_ujs_edu_cn"

    static func safariApplicationNameForUserAgent(
        osVersion: OperatingSystemVersion = ProcessInfo.processInfo.operatingSystemVersion,
        isPad: Bool
    ) -> String {
        let major = max(osVersion.majorVersion, 17)
        let minor = max(osVersion.minorVersion, 0)
        let version = "\(major).\(minor)"
        if isPad {
            return "Version/\(version) Safari/605.1.15"
        }
        return "Version/\(version) Mobile/15E148 Safari/604.1"
    }

    @MainActor
    static func applySafariCompatibleUserAgent(to configuration: WKWebViewConfiguration) {
        configuration.applicationNameForUserAgent = safariApplicationNameForUserAgent(
            isPad: UIDevice.current.userInterfaceIdiom == .pad
        )
    }

    static func sanitizeLandingUrl(
        _ currentUrl: String,
        fallbackLoginUrl: String,
        viaWebVpn: Bool,
        campusSessionClient: CampusSessionClient
    ) -> String {
        if campusSessionClient.isAllowedWebLoginUrl(url: currentUrl, viaWebVpn: viaWebVpn) {
            return currentUrl
        }
        return fallbackLoginUrl
    }

    static func shouldAutoSubmitWebLogin(
        landedUrl: String,
        viaWebVpn: Bool,
        syncedCookies: [SyncedWebCookie],
        campusSessionClient: CampusSessionClient
    ) -> Bool {
        guard campusSessionClient.isAllowedWebLoginUrl(url: landedUrl, viaWebVpn: viaWebVpn) else {
            return false
        }
        if viaWebVpn {
            guard landedUrl == webVpnGatewayRootUrl else { return false }
            return syncedCookies.contains {
                $0.domain == "webvpn.ujs.edu.cn" &&
                    $0.path == "/" &&
                    $0.name == webVpnTicketCookieName &&
                    !$0.value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            }
        }
        let onLoginPage = landedUrl.localizedCaseInsensitiveContains("/cas/login")
        return !onLoginPage && syncedCookies.contains {
            $0.name.caseInsensitiveCompare("CASTGC") == .orderedSame &&
                !$0.value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
    }

    static func validatedManualSyncUrl(
        _ activeUrl: String?,
        viaWebVpn: Bool,
        campusSessionClient: CampusSessionClient
    ) -> String? {
        guard let activeUrl = activeUrl?.trimmingCharacters(in: .whitespacesAndNewlines),
              !activeUrl.isEmpty,
              campusSessionClient.isAllowedWebLoginUrl(url: activeUrl, viaWebVpn: viaWebVpn) else {
            return nil
        }
        return activeUrl
    }

    @MainActor
    final class SubmitGate {
        private(set) var isClosed = false

        func closeForCancel() {
            isClosed = true
        }

        func tryBeginSubmit() -> Bool {
            guard !isClosed else { return false }
            isClosed = true
            return true
        }
    }

    static func mapNativeCookies(_ cookies: [HTTPCookie]) -> [SyncedWebCookie] {
        cookies.compactMap { cookie in
            let rawDomain = cookie.domain.lowercased()
            let domain = rawDomain.hasPrefix(".") ? String(rawDomain.dropFirst()) : rawDomain
            guard (domain == "ujs.edu.cn" || domain.hasSuffix(".ujs.edu.cn")),
                  !cookie.value.isEmpty else {
                return nil
            }
            return SyncedWebCookie(
                name: cookie.name,
                value: cookie.value,
                domain: domain,
                path: cookie.path.isEmpty ? "/" : cookie.path,
                secure: cookie.isSecure,
                httpOnly: cookie.isHTTPOnly
            )
        }
    }
}
