import SwiftUI
import UIKit
import WebKit
@preconcurrency import UJSBoxShared

struct CardWebAuthSheet: View {
    @Environment(UjsSession.self) private var session
    let plan: CardWebAuthPlan
    let isPlanActive: () -> Bool
    let onComplete: (String) -> Void
    let onCancel: () -> Void

    @State private var blockedNotice: String?
    @State private var securityTerminated = false
    @State private var settled = false

    private func cancelOnce() {
        guard !settled else { return }
        settled = true
        if isPlanActive() {
            onCancel()
        }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Text("\(plan.viaWebVpn ? "WebVPN 网关" : "校内直连") · 正在通过学校官方认证连接校园卡，完成后自动同步授权并清除网页数据。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.vertical, UjsSpacing.sm)
                    .background(UjsSemanticColors.surfaceSecondary)

                if let blockedNotice {
                    Text(blockedNotice)
                        .font(.footnote)
                        .foregroundStyle(UjsSemanticColors.warningTint)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, UjsSpacing.lg)
                        .padding(.vertical, UjsSpacing.sm)
                        .background(UjsSemanticColors.surfaceSecondary)
                }

                if securityTerminated {
                    VStack(spacing: UjsSpacing.md) {
                        Button {
                            cancelOnce()
                        } label: {
                            Text("关闭并返回")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .padding(UjsSpacing.lg)
                } else {
                    CardWebAuthRepresentable(
                        plan: plan,
                        tryBeginLaunch: { session.tryBeginCardAuthLaunch(plan) },
                        isPlanActive: isPlanActive,
                        onBlockedChange: { blockedNotice = $0 },
                        onRecreationDetected: { cancelOnce() },
                        onSecurityTerminated: { reason in
                            blockedNotice = reason
                            securityTerminated = true
                        },
                        onTokenCaptured: { token in
                            guard !settled, !securityTerminated else { return }
                            settled = true
                            if isPlanActive() {
                                onComplete(token)
                            }
                        }
                    )
                }
            }
            .navigationTitle("校园卡会话授权")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        cancelOnce()
                    } label: {
                        Text("取消")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
        }
    }
}

private struct CardWebAuthRepresentable: UIViewRepresentable {
    let plan: CardWebAuthPlan
    let tryBeginLaunch: () -> Bool
    let isPlanActive: () -> Bool
    let onBlockedChange: (String?) -> Void
    let onRecreationDetected: () -> Void
    let onSecurityTerminated: (String) -> Void
    let onTokenCaptured: (String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(
            plan: plan,
            tryBeginLaunch: tryBeginLaunch,
            isPlanActive: isPlanActive,
            onBlockedChange: onBlockedChange,
            onRecreationDetected: onRecreationDetected,
            onSecurityTerminated: onSecurityTerminated,
            onTokenCaptured: onTokenCaptured
        )
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.defaultWebpagePreferences.allowsContentJavaScript = true

        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        context.coordinator.startLoading(in: webView)
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {}

    static func dismantleUIView(_ webView: WKWebView, coordinator: Coordinator) {
        coordinator.cleanup(webView: webView)
    }

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate {
        private let plan: CardWebAuthPlan
        private let tryBeginLaunch: () -> Bool
        private let isPlanActive: () -> Bool
        private let onBlockedChange: (String?) -> Void
        private let onRecreationDetected: () -> Void
        private let onSecurityTerminated: (String) -> Void
        private let onTokenCaptured: (String) -> Void
        private var started = false
        private var settled = false
        private var terminated = false
        private var documentGeneration: UInt64 = 0
        private var pendingMainFrameResponseURL: String?
        private var committedNavigationID: ObjectIdentifier?
        private var committedCardDocument = false
        private var committedTopURL = ""
        private var loadTask: Task<Void, Never>?
        private var pollTask: Task<Void, Never>?
        private var urlObservation: NSKeyValueObservation?

        init(
            plan: CardWebAuthPlan,
            tryBeginLaunch: @escaping () -> Bool,
            isPlanActive: @escaping () -> Bool,
            onBlockedChange: @escaping (String?) -> Void,
            onRecreationDetected: @escaping () -> Void,
            onSecurityTerminated: @escaping (String) -> Void,
            onTokenCaptured: @escaping (String) -> Void
        ) {
            self.plan = plan
            self.tryBeginLaunch = tryBeginLaunch
            self.isPlanActive = isPlanActive
            self.onBlockedChange = onBlockedChange
            self.onRecreationDetected = onRecreationDetected
            self.onSecurityTerminated = onSecurityTerminated
            self.onTokenCaptured = onTokenCaptured
        }

        func startLoading(in webView: WKWebView) {
            guard !started else { return }
            started = true
            guard tryBeginLaunch() else {
                Task { @MainActor in
                    await abortAuthForRecreation(webView: webView)
                }
                return
            }
            loadTask = Task { @MainActor in
                let store = webView.configuration.websiteDataStore
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
                guard !Task.isCancelled, !settled, !terminated, isPlanActive() else { return }
                guard CardNavigationPolicy.shared.isAllowedAuthUrl(url: plan.loginUrl),
                      CardWebPolicy.matchesCardPlanRoute(plan.loginUrl, viaWebVpn: plan.viaWebVpn),
                      let url = URL(string: plan.loginUrl) else {
                    await abortAuth(webView: webView, reason: "认证地址未通过安全校验，已中止加载。")
                    return
                }
                for cookie in plan.syncedCookies {
                    let origin = CardWebPolicy.cardCookieOriginURL(for: cookie, fallback: url)
                    let header = CardWebPolicy.formatCardSetCookieHeader(cookie)
                    let parsed = HTTPCookie.cookies(withResponseHeaderFields: ["Set-Cookie": header], for: origin)
                    for item in parsed {
                        await store.httpCookieStore.setCookie(item)
                    }
                }
                guard !Task.isCancelled, !settled, !terminated, isPlanActive() else { return }
                observeSPAHistoryURL(in: webView)
                webView.load(URLRequest(url: url))
            }
        }

        private func observeSPAHistoryURL(in webView: WKWebView) {
            urlObservation?.invalidate()
            urlObservation = webView.observe(\.url, options: [.new]) { [weak self, weak webView] _, _ in
                Task { @MainActor [weak self, weak webView] in
                    guard let self, let webView, !self.settled, !self.terminated, self.isPlanActive() else { return }
                    guard let updated = webView.url?.absoluteString,
                          !updated.isEmpty,
                          updated != "about:blank",
                          updated != self.committedTopURL else {
                        return
                    }
                    guard CardNavigationPolicy.shared.isAllowedAuthUrl(url: updated),
                          CardWebPolicy.matchesCardPlanRoute(updated, viaWebVpn: self.plan.viaWebVpn) else {
                        self.committedCardDocument = false
                        self.committedTopURL = ""
                        self.documentGeneration &+= 1
                        self.pollTask?.cancel()
                        await self.abortAuth(webView: webView, reason: "检测到非校内认证跳转，已终止连接并清理临时会话。")
                        return
                    }
                    // Never promote an uncommitted or non-card upstream document (e.g. pass.ujs.edu.cn under WebVPN)
                    // via history.replaceState; stop reading immediately if a card document rewrites off-upstream.
                    guard self.committedCardDocument else {
                        return
                    }
                    guard CardNavigationPolicy.shared.isCardOrigin(url: updated) else {
                        self.committedCardDocument = false
                        self.committedTopURL = ""
                        self.documentGeneration &+= 1
                        self.pollTask?.cancel()
                        return
                    }
                    self.committedTopURL = updated
                    if CardWebPolicy.isCardLoginLandingURL(updated, viaWebVpn: self.plan.viaWebVpn) {
                        self.startPollingToken(in: webView, expectedGeneration: self.documentGeneration)
                    } else {
                        self.pollTask?.cancel()
                    }
                }
            }
        }

        func cleanup(webView: WKWebView) {
            settled = true
            terminated = true
            documentGeneration &+= 1
            pendingMainFrameResponseURL = nil
            committedNavigationID = nil
            committedCardDocument = false
            committedTopURL = ""
            urlObservation?.invalidate()
            urlObservation = nil
            loadTask?.cancel()
            loadTask = nil
            pollTask?.cancel()
            pollTask = nil
            webView.evaluateJavaScript("try { sessionStorage.clear(); localStorage.clear(); } catch (_) {}", completionHandler: nil)
            webView.stopLoading()
            webView.navigationDelegate = nil
            let store = webView.configuration.websiteDataStore
            Task { @MainActor in
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
            }
        }

        private func abortAuthForRecreation(webView: WKWebView) async {
            guard !terminated else { return }
            terminated = true
            settled = true
            documentGeneration &+= 1
            pendingMainFrameResponseURL = nil
            committedNavigationID = nil
            committedCardDocument = false
            committedTopURL = ""
            urlObservation?.invalidate()
            urlObservation = nil
            pollTask?.cancel()
            webView.stopLoading()
            await webView.configuration.websiteDataStore.removeData(
                ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
                modifiedSince: .distantPast
            )
            webView.navigationDelegate = nil
            onRecreationDetected()
        }

        private func abortAuth(webView: WKWebView, reason: String) async {
            guard !terminated else { return }
            terminated = true
            settled = true
            documentGeneration &+= 1
            pendingMainFrameResponseURL = nil
            committedNavigationID = nil
            committedCardDocument = false
            committedTopURL = ""
            urlObservation?.invalidate()
            urlObservation = nil
            pollTask?.cancel()
            webView.stopLoading()
            _ = try? await webView.evaluateJavaScript("try { sessionStorage.clear(); localStorage.clear(); 'cleared'; } catch (_) { 'failed'; }")
            await webView.configuration.websiteDataStore.removeData(
                ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
                modifiedSince: .distantPast
            )
            webView.navigationDelegate = nil
            onSecurityTerminated(reason)
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction
        ) async -> WKNavigationActionPolicy {
            guard !terminated, isPlanActive(), let candidate = navigationAction.request.url?.absoluteString else {
                onBlockedChange("已拦截空目标链接。")
                return .cancel
            }
            if CardNavigationPolicy.shared.isAllowedAuthUrl(url: candidate),
               CardWebPolicy.matchesCardPlanRoute(candidate, viaWebVpn: plan.viaWebVpn) {
                onBlockedChange(nil)
                return .allow
            }
            onBlockedChange("已拦截非校内认证链接，仅允许校园卡与统一身份认证官方站点。")
            return .cancel
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationResponse: WKNavigationResponse
        ) async -> WKNavigationResponsePolicy {
            guard !terminated, isPlanActive() else {
                return .cancel
            }
            guard navigationResponse.isForMainFrame else {
                return .allow
            }
            guard let responseURL = navigationResponse.response.url?.absoluteString,
                  CardNavigationPolicy.shared.isAllowedAuthUrl(url: responseURL),
                  CardWebPolicy.matchesCardPlanRoute(responseURL, viaWebVpn: plan.viaWebVpn) else {
                pendingMainFrameResponseURL = nil
                await abortAuth(webView: webView, reason: "检测到非校内认证响应，已终止连接并清理临时会话。")
                return .cancel
            }
            // Capture the authoritative HTTP main-frame response URL before any page JS can mutate history.
            pendingMainFrameResponseURL = responseURL
            return .allow
        }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            documentGeneration &+= 1
            pendingMainFrameResponseURL = nil
            committedNavigationID = nil
            committedCardDocument = false
            committedTopURL = ""
            pollTask?.cancel()
        }

        func webView(_ webView: WKWebView, didCommit navigation: WKNavigation!) {
            let responseURL = pendingMainFrameResponseURL
            pendingMainFrameResponseURL = nil
            pollTask?.cancel()
            guard !settled,
                  !terminated,
                  isPlanActive(),
                  let navigation,
                  let committedURL = webView.url?.absoluteString,
                  let verifiedResponseURL = responseURL,
                  CardNavigationPolicy.shared.isAllowedAuthUrl(url: committedURL),
                  CardWebPolicy.matchesCardPlanRoute(committedURL, viaWebVpn: plan.viaWebVpn),
                  CardNavigationPolicy.shared.isAllowedAuthUrl(url: verifiedResponseURL),
                  CardWebPolicy.matchesCardPlanRoute(verifiedResponseURL, viaWebVpn: plan.viaWebVpn) else {
                documentGeneration &+= 1
                committedNavigationID = nil
                committedCardDocument = false
                committedTopURL = ""
                return
            }
            // Pin committed upstream & WKNavigation identity once at commit time from both the main-frame
            // HTTP response and committed URL; didFinish can never re-grant trust from mutable webView.url.
            documentGeneration &+= 1
            committedNavigationID = ObjectIdentifier(navigation)
            committedTopURL = committedURL
            committedCardDocument = CardNavigationPolicy.shared.isCardOrigin(url: verifiedResponseURL)
                && CardNavigationPolicy.shared.isCardOrigin(url: committedURL)
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            if CardWebPolicy.isCertificateFailureError(error) {
                Task { @MainActor in
                    await abortAuth(webView: webView, reason: "学校安全证书校验失败，已终止连接并清理临时会话。")
                }
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            if CardWebPolicy.isCertificateFailureError(error) {
                Task { @MainActor in
                    await abortAuth(webView: webView, reason: "学校安全证书校验失败，已终止连接并清理临时会话。")
                }
            }
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            // Only start polling for the exact WKNavigation already verified as card upstream at didCommit;
            // never re-trust mutable webView.url on didFinish or accept late callbacks from prior navigations.
            guard !settled,
                  !terminated,
                  isPlanActive(),
                  let navigation,
                  committedNavigationID == ObjectIdentifier(navigation),
                  committedCardDocument,
                  let landed = webView.url?.absoluteString,
                  CardNavigationPolicy.shared.isCardOrigin(url: landed),
                  CardWebPolicy.matchesCardPlanRoute(landed, viaWebVpn: plan.viaWebVpn) else {
                pollTask?.cancel()
                return
            }
            committedTopURL = landed
            guard CardWebPolicy.isCardLoginLandingURL(landed, viaWebVpn: plan.viaWebVpn) else {
                pollTask?.cancel()
                return
            }
            startPollingToken(in: webView, expectedGeneration: documentGeneration)
        }

        private func startPollingToken(in webView: WKWebView, expectedGeneration: UInt64) {
            pollTask?.cancel()
            pollTask = Task { @MainActor [weak self, weak webView] in
                for _ in 0..<120 {
                    guard let self, let webView,
                          !self.settled,
                          !self.terminated,
                          !Task.isCancelled,
                          self.isPlanActive(),
                          self.committedCardDocument,
                          self.documentGeneration == expectedGeneration else {
                        return
                    }
                    let currentUrl = webView.url?.absoluteString ?? ""
                    guard CardWebPolicy.isCardLoginLandingURL(currentUrl, viaWebVpn: self.plan.viaWebVpn) else {
                        return
                    }
                    let script = "(() => { try { return sessionStorage.getItem('access_token') || ''; } catch (_) { return ''; } })()"
                    if let raw = try? await webView.evaluateJavaScript(script) as? String {
                        guard !self.settled,
                              !self.terminated,
                              !Task.isCancelled,
                              self.isPlanActive(),
                              self.committedCardDocument,
                              self.documentGeneration == expectedGeneration else {
                            return
                        }
                        let token = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                        let verifiedUrl = webView.url?.absoluteString ?? ""
                        if !token.isEmpty,
                           CardWebPolicy.isCardLoginLandingURL(verifiedUrl, viaWebVpn: self.plan.viaWebVpn) {
                            self.settled = true
                            self.onTokenCaptured(token)
                            return
                        }
                    }
                    try? await Task.sleep(for: .milliseconds(700))
                }
            }
        }
    }
}
