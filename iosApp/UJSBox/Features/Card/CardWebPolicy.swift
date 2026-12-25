import Foundation
@preconcurrency import UJSBoxShared

struct CardWebAuthPresentation: Identifiable {
    let id: ObjectIdentifier
    let plan: CardWebAuthPlan

    init(plan: CardWebAuthPlan) {
        self.id = ObjectIdentifier(plan)
        self.plan = plan
    }
}

struct CardRechargePresentation: Identifiable {
    let id: ObjectIdentifier
    let plan: CardRechargeLaunchPlan

    init(plan: CardRechargeLaunchPlan) {
        self.id = ObjectIdentifier(plan)
        self.plan = plan
    }
}

enum CardWebPolicy {
    private static let webVpnHost = "webvpn.ujs.edu.cn"

    static func matchesCardPlanRoute(_ urlString: String, viaWebVpn: Bool) -> Bool {
        guard let host = URL(string: urlString)?.host?.lowercased(), !host.isEmpty else { return false }
        return viaWebVpn ? host == webVpnHost : host != webVpnHost
    }

    static func isCardLoginLandingURL(_ urlString: String, viaWebVpn: Bool) -> Bool {
        guard CardNavigationPolicy.shared.isCardOrigin(url: urlString),
              matchesCardPlanRoute(urlString, viaWebVpn: viaWebVpn),
              let rawPath = URL(string: urlString)?.path else {
            return false
        }
        let upstreamPath: String
        if viaWebVpn {
            // Under WebVPN, strip only the /https/<hex> or /https-443/<hex> gateway prefix so non-root /other/plat/ is rejected.
            let parts = rawPath.split(separator: "/", omittingEmptySubsequences: true)
            guard parts.count >= 2,
                  parts[0].lowercased() == "https" || parts[0].lowercased() == "https-443",
                  parts[1].allSatisfy({ $0.isHexDigit }) else {
                return false
            }
            let remainder = parts.dropFirst(2)
            upstreamPath = "/" + remainder.joined(separator: "/")
        } else {
            upstreamPath = rawPath
        }
        let lowered = upstreamPath.lowercased()
        let trimmed = lowered.count > 1 ? lowered.trimmingCharacters(in: CharacterSet(charactersIn: "/")).prependingLeadingSlash() : lowered
        let isRootPlat = trimmed == "/plat" || trimmed.hasPrefix("/plat/")
        let isLoginForm = trimmed == "/plat/login" || trimmed.hasPrefix("/plat/login/")
        return isRootPlat && !isLoginForm
    }

    static func isCertificateFailureError(_ error: Error) -> Bool {
        let nsError = error as NSError
        guard nsError.domain == NSURLErrorDomain else { return false }
        switch nsError.code {
        case NSURLErrorSecureConnectionFailed,
             NSURLErrorServerCertificateHasBadDate,
             NSURLErrorServerCertificateUntrusted,
             NSURLErrorServerCertificateHasUnknownRoot,
             NSURLErrorServerCertificateNotYetValid,
             NSURLErrorClientCertificateRejected,
             NSURLErrorClientCertificateRequired:
            return true
        default:
            return false
        }
    }

    static func buildSessionBootstrapHTML(
        kind: CardRechargeKind,
        accessToken: String,
        targetUrl: String
    ) -> String {
        let quotedToken = jsonEscapedJSString(accessToken)
        let quotedTarget = jsonEscapedJSString(targetUrl)
        if kind != .electricity {
            return "<!doctype html><meta charset=\"utf-8\"><script>" +
                "sessionStorage.setItem('access_token',\(quotedToken));" +
                "sessionStorage.setItem('token_type','bearer');" +
                "sessionStorage.setItem('agentType','h5');" +
                "location.replace(\(quotedTarget));" +
                "</script>"
        }
        return "<!doctype html><meta charset=\"utf-8\"><script>(async()=>{" +
            "const t=\(quotedToken);" +
            "const target=\(quotedTarget);" +
            "sessionStorage.setItem('access_token',t);" +
            "sessionStorage.setItem('access_token_pay',t);" +
            "sessionStorage.setItem('loginType_pay','1');" +
            "sessionStorage.setItem('token_type','bearer');" +
            "sessionStorage.setItem('agentType','h5');" +
            "let closed=false;" +
            "const c=new AbortController();" +
            "window.__ujsboxAbortBootstrap=()=>{closed=true;try{c.abort();}catch(_){}};" +
            "window.addEventListener('pagehide',window.__ujsboxAbortBootstrap,{once:true});" +
            "const id=setTimeout(()=>c.abort(),1500);" +
            "try{" +
            "const u=new URL('../charge/user/caslogin_userxx',target).href;" +
            "const r=await fetch(u,{method:'GET',mode:'same-origin',redirect:'error',cache:'no-store',credentials:'same-origin',headers:{'synjones-auth':'bearer '+t},signal:c.signal});" +
            "if(r.ok){const d=await r.json();if(d&&d.user){sessionStorage.setItem('userInfo_pay',JSON.stringify(d.user));}}" +
            "}catch(_){}finally{clearTimeout(id);delete window.__ujsboxAbortBootstrap;}" +
            "if(!closed){location.replace(target);}" +
            "})();</script>"
    }

    private static func jsonEscapedJSString(_ value: String) -> String {
        guard let data = try? JSONEncoder().encode(value),
              let encoded = String(data: data, encoding: .utf8) else {
            return "\"\""
        }
        return encoded.replacingOccurrences(of: "<", with: "\\u003c")
    }

    static func cardCookieOriginURL(for cookie: SyncedWebCookie, fallback: URL) -> URL {
        let host = cookie.domain
            .trimmingCharacters(in: CharacterSet(charactersIn: "."))
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !host.isEmpty else { return fallback }
        let scheme = cookie.secure ? "https" : "http"
        let rawPath = cookie.path.isEmpty ? "/" : cookie.path
        let path = rawPath.hasPrefix("/") ? rawPath : "/\(rawPath)"
        return URL(string: "\(scheme)://\(host)\(path)") ?? fallback
    }

    static func formatCardSetCookieHeader(_ cookie: SyncedWebCookie) -> String {
        var parts = ["\(cookie.name)=\(cookie.value)", "Path=\(cookie.path.isEmpty ? "/" : cookie.path)"]
        if cookie.secure { parts.append("Secure") }
        if cookie.httpOnly { parts.append("HttpOnly") }
        return parts.joined(separator: "; ")
    }
}

private extension String {
    func prependingLeadingSlash() -> String {
        hasPrefix("/") ? self : "/\(self)"
    }
}
