import Foundation
import WebKit
@preconcurrency import UJSBoxShared

/// Headless isolated WKWebView fallback that runs in-origin `lib-mtop` requests when direct HTTP hits
/// WAF/baxia checks. Never displays any webpage to the user.
@MainActor
enum ParcelSilentWebExtractor {
    static func extract(startScript: String, pollScript: String) async -> (String?, ParcelSilentExtractFailure?) {
        let runner = Runner()
        return await runner.run(startScript: startScript, pollScript: pollScript)
    }

    @MainActor
    private final class Runner: NSObject, WKNavigationDelegate {
        private var pageLoaded = false
        private var redirectFailure: ParcelSilentExtractFailure?
        private var loadFailed = false

        func run(startScript: String, pollScript: String) async -> (String?, ParcelSilentExtractFailure?) {
            let config = WKWebViewConfiguration()
            config.websiteDataStore = ParcelWebSessionStore.shared.makeDataStore()
            config.defaultWebpagePreferences.allowsContentJavaScript = true
            let webView = WKWebView(frame: .zero, configuration: config)
            webView.navigationDelegate = self
            ParcelWebSessionStore.shared.register(webView)
            defer {
                ParcelWebSessionStore.shared.unregister(webView)
                webView.stopLoading()
                webView.navigationDelegate = nil
            }

            guard let url = URL(string: ParcelWebPolicy.shared.TAOBAO_IDENTITY_URL) else {
                return (nil, .networkError)
            }
            webView.load(URLRequest(url: url))

            let loadDeadline = Date().addingTimeInterval(12)
            while !pageLoaded && redirectFailure == nil && !loadFailed && Date() < loadDeadline {
                if Task.isCancelled { return (nil, nil) }
                try? await Task.sleep(nanoseconds: 200_000_000)
            }
            if let failure = redirectFailure { return (nil, failure) }
            guard pageLoaded && !loadFailed else { return (nil, .networkError) }

            _ = try? await webView.evaluateJavaScript(startScript)
            let pollDeadline = Date().addingTimeInterval(12)
            while Date() < pollDeadline {
                if Task.isCancelled { return (nil, nil) }
                try? await Task.sleep(nanoseconds: 350_000_000)
                if let failure = redirectFailure { return (nil, failure) }
                if let raw = try? await webView.evaluateJavaScript(pollScript) as? String,
                   let data = raw.data(using: .utf8),
                   let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let status = obj["status"] as? String,
                   status != "pending" {
                    if status == "ok", let payloadObj = obj["payload"],
                       JSONSerialization.isValidJSONObject(payloadObj),
                       let payloadData = try? JSONSerialization.data(withJSONObject: payloadObj),
                       let payloadStr = String(data: payloadData, encoding: .utf8) {
                        return (payloadStr, nil)
                    }
                    return (nil, .networkError)
                }
            }
            return (nil, .networkError)
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction
        ) async -> WKNavigationActionPolicy {
            guard let candidate = navigationAction.request.url?.absoluteString else { return .cancel }
            if ParcelWebPolicy.shared.classifyNavigation(raw: candidate) == .blockExternal {
                return .cancel
            }
            if ParcelWebPolicy.shared.isAuthOrChallengeUrl(raw: candidate) {
                let lower = candidate.lowercased()
                if lower.contains("punish") || lower.contains("verify") || lower.contains("baxia") {
                    redirectFailure = .riskControl
                } else {
                    redirectFailure = .loginRequired
                }
                return .cancel
            }
            return .allow
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            if let current = webView.url?.absoluteString,
               !ParcelWebPolicy.shared.isAuthOrChallengeUrl(raw: current),
               ParcelWebPolicy.shared.isAllowedNavigationUrl(raw: current) {
                pageLoaded = true
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            loadFailed = true
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            if redirectFailure == nil { loadFailed = true }
        }
    }
}
