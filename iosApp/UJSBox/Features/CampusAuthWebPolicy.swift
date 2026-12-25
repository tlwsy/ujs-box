import Foundation
@preconcurrency import UJSBoxShared

enum CampusAuthWebPolicy {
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
