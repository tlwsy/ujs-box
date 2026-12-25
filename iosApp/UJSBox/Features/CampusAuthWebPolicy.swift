import Foundation
import UIKit
import WebKit
@preconcurrency import UJSBoxShared

enum CampusAuthWebPolicy {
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
        campusSessionClient: CampusSessionClient
    ) -> String {
        if (try? campusSessionClient.resolveTargetUrl(campusUrl: currentUrl)) != nil {
            return currentUrl
        }
        return fallbackLoginUrl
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
