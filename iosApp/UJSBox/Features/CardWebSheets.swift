import SwiftUI
import UIKit
import WebKit
@preconcurrency import UJSBoxShared

private let webVpnHost = "webvpn.ujs.edu.cn"

private func matchesCardPlanRoute(_ urlString: String, viaWebVpn: Bool) -> Bool {
    guard let host = URL(string: urlString)?.host?.lowercased(), !host.isEmpty else { return false }
    return viaWebVpn ? host == webVpnHost : host != webVpnHost
}

private func isCardLoginLandingURL(_ urlString: String, viaWebVpn: Bool) -> Bool {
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

private extension String {
    func prependingLeadingSlash() -> String {
        hasPrefix("/") ? self : "/\(self)"
    }
}

private func isCertificateFailureError(_ error: Error) -> Bool {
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
                      matchesCardPlanRoute(plan.loginUrl, viaWebVpn: plan.viaWebVpn),
                      let url = URL(string: plan.loginUrl) else {
                    await abortAuth(webView: webView, reason: "认证地址未通过安全校验，已中止加载。")
                    return
                }
                for cookie in plan.syncedCookies {
                    let origin = cardCookieOriginURL(for: cookie, fallback: url)
                    let header = formatCardSetCookieHeader(cookie)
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
                          matchesCardPlanRoute(updated, viaWebVpn: self.plan.viaWebVpn) else {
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
                    if isCardLoginLandingURL(updated, viaWebVpn: self.plan.viaWebVpn) {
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
               matchesCardPlanRoute(candidate, viaWebVpn: plan.viaWebVpn) {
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
                  matchesCardPlanRoute(responseURL, viaWebVpn: plan.viaWebVpn) else {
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
                  matchesCardPlanRoute(committedURL, viaWebVpn: plan.viaWebVpn),
                  CardNavigationPolicy.shared.isAllowedAuthUrl(url: verifiedResponseURL),
                  matchesCardPlanRoute(verifiedResponseURL, viaWebVpn: plan.viaWebVpn) else {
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
            if isCertificateFailureError(error) {
                Task { @MainActor in
                    await abortAuth(webView: webView, reason: "学校安全证书校验失败，已终止连接并清理临时会话。")
                }
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            if isCertificateFailureError(error) {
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
                  matchesCardPlanRoute(landed, viaWebVpn: plan.viaWebVpn) else {
                pollTask?.cancel()
                return
            }
            committedTopURL = landed
            guard isCardLoginLandingURL(landed, viaWebVpn: plan.viaWebVpn) else {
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
                    guard isCardLoginLandingURL(currentUrl, viaWebVpn: self.plan.viaWebVpn) else {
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
                           isCardLoginLandingURL(verifiedUrl, viaWebVpn: self.plan.viaWebVpn) {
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

struct CardRechargeWebSheet: View {
    @Environment(UjsSession.self) private var session
    let plan: CardRechargeLaunchPlan
    let isPlanActive: () -> Bool
    let onFinished: (String?) -> Void

    @State private var blockedNotice: String?
    @State private var handedToWechat = false
    @State private var isolationTerminated = false
    @State private var pendingWechatURL: URL?
    @State private var settled = false

    private var alreadyBootstrappedOrHandedOff: Bool {
        session.isCardRechargeHandedToWechat(plan)
    }

    private func finishOnce() {
        guard !settled else { return }
        settled = true
        pendingWechatURL = nil
        let (didSettle, capturedOrderId) = session.settleCardRecharge(plan)
        if didSettle && isPlanActive() {
            onFinished(capturedOrderId)
        }
    }

    private func launchWechatOnce(_ url: URL) {
        guard !settled, !isolationTerminated, isPlanActive(),
              CardNavigationPolicy.shared.isAllowedWechatPayUrl(url: url.absoluteString),
              session.tryBeginCardWechatHandoff(plan) else {
            return
        }
        handedToWechat = true
        Task { @MainActor in
            let opened = await UIApplication.shared.open(url)
            if opened {
                blockedNotice = nil
            } else {
                session.rollbackCardWechatHandoff(plan)
                handedToWechat = false
                blockedNotice = "未找到可处理支付的微信客户端，原订单已保留。"
            }
        }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Text(handedToWechat || alreadyBootstrappedOrHandedOff
                    ? "已跳转微信支付。完成付款后请点右上角「完成返回」，将自动刷新余额并核对订单。"
                    : "\(plan.viaWebVpn ? "WebVPN 网关" : "学校官方通道") · 金额选择与支付确认均在学校官方页面完成；关闭后将自动刷新余额或电量。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.vertical, UjsSpacing.sm)
                    .background(UjsSemanticColors.surfaceSecondary)

                if let blockedNotice {
                    HStack(spacing: UjsSpacing.sm) {
                        Text(blockedNotice)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.warningTint)
                        Spacer(minLength: 0)
                        Button {
                            finishOnce()
                        } label: {
                            Text("返回核对")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                    }
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.vertical, UjsSpacing.sm)
                    .background(UjsSemanticColors.surfaceSecondary)
                }

                if isolationTerminated {
                    VStack(spacing: UjsSpacing.md) {
                        Button {
                            finishOnce()
                        } label: {
                            Text("返回并核对余额")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .padding(UjsSpacing.lg)
                } else {
                    CardRechargeRepresentable(
                        plan: plan,
                        tryBeginLaunch: { session.tryBeginCardRechargeLaunch(plan) },
                        isPlanActive: isPlanActive,
                        hasHandedToWechat: { session.isCardRechargeHandedToWechat(plan) },
                        onBlockedChange: { blockedNotice = $0 },
                        onOrderCaptured: { session.recordCardCheckoutOrderId(plan, orderId: $0) },
                        onDirectWechatHandoff: { url in launchWechatOnce(url) },
                        onRequestWechatConfirmation: { url in pendingWechatURL = url },
                        onRecreationDetected: { finishOnce() },
                        onIsolationTerminated: { reason in
                            blockedNotice = reason
                            isolationTerminated = true
                        }
                    )
                }
            }
            .navigationTitle(plan.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        finishOnce()
                    } label: {
                        Text("关闭")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        finishOnce()
                    } label: {
                        Text("完成返回")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
            .alert(
                "打开微信完成支付",
                isPresented: Binding(
                    get: { pendingWechatURL != nil },
                    set: { shown in if !shown { pendingWechatURL = nil } }
                ),
                presenting: pendingWechatURL
            ) { url in
                Button("前往微信支付") {
                    pendingWechatURL = nil
                    launchWechatOnce(url)
                }
                Button("取消", role: .cancel) {
                    pendingWechatURL = nil
                }
            } message: { _ in
                Text("学校官方收银台请求拉起微信支付。请确认金额无误后前往微信，支付完成后返回核对余额。")
            }
        }
    }
}

private struct CardRechargeRepresentable: UIViewRepresentable {
    let plan: CardRechargeLaunchPlan
    let tryBeginLaunch: () -> Bool
    let isPlanActive: () -> Bool
    let hasHandedToWechat: () -> Bool
    let onBlockedChange: (String?) -> Void
    let onOrderCaptured: (String) -> Void
    let onDirectWechatHandoff: (URL) -> Void
    let onRequestWechatConfirmation: (URL) -> Void
    let onRecreationDetected: () -> Void
    let onIsolationTerminated: (String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(
            plan: plan,
            tryBeginLaunch: tryBeginLaunch,
            isPlanActive: isPlanActive,
            hasHandedToWechat: hasHandedToWechat,
            onBlockedChange: onBlockedChange,
            onOrderCaptured: onOrderCaptured,
            onDirectWechatHandoff: onDirectWechatHandoff,
            onRequestWechatConfirmation: onRequestWechatConfirmation,
            onRecreationDetected: onRecreationDetected,
            onIsolationTerminated: onIsolationTerminated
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
        private let plan: CardRechargeLaunchPlan
        private let tryBeginLaunch: () -> Bool
        private let isPlanActive: () -> Bool
        private let hasHandedToWechat: () -> Bool
        private let onBlockedChange: (String?) -> Void
        private let onOrderCaptured: (String) -> Void
        private let onDirectWechatHandoff: (URL) -> Void
        private let onRequestWechatConfirmation: (URL) -> Void
        private let onRecreationDetected: () -> Void
        private let onIsolationTerminated: (String) -> Void
        private var started = false
        private var terminated = false
        private var refererOrigin = "https://ykt.ujs.edu.cn/"
        private var loadTask: Task<Void, Never>?

        init(
            plan: CardRechargeLaunchPlan,
            tryBeginLaunch: @escaping () -> Bool,
            isPlanActive: @escaping () -> Bool,
            hasHandedToWechat: @escaping () -> Bool,
            onBlockedChange: @escaping (String?) -> Void,
            onOrderCaptured: @escaping (String) -> Void,
            onDirectWechatHandoff: @escaping (URL) -> Void,
            onRequestWechatConfirmation: @escaping (URL) -> Void,
            onRecreationDetected: @escaping () -> Void,
            onIsolationTerminated: @escaping (String) -> Void
        ) {
            self.plan = plan
            self.tryBeginLaunch = tryBeginLaunch
            self.isPlanActive = isPlanActive
            self.hasHandedToWechat = hasHandedToWechat
            self.onBlockedChange = onBlockedChange
            self.onOrderCaptured = onOrderCaptured
            self.onDirectWechatHandoff = onDirectWechatHandoff
            self.onRequestWechatConfirmation = onRequestWechatConfirmation
            self.onRecreationDetected = onRecreationDetected
            self.onIsolationTerminated = onIsolationTerminated
        }

        func startLoading(in webView: WKWebView) {
            guard !started else { return }
            started = true
            guard tryBeginLaunch() else {
                Task { @MainActor in
                    await abortForRecreation(webView: webView)
                }
                return
            }
            loadTask = Task { @MainActor in
                let store = webView.configuration.websiteDataStore
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
                guard !Task.isCancelled, !terminated, isPlanActive() else { return }
                guard CardNavigationPolicy.shared.isAllowedWebUrl(url: plan.targetUrl),
                      CardNavigationPolicy.shared.isCardOrigin(url: plan.targetUrl),
                      matchesCardPlanRoute(plan.targetUrl, viaWebVpn: plan.viaWebVpn),
                      matchesCardPlanRoute(plan.originUrl, viaWebVpn: plan.viaWebVpn),
                      let baseURL = URL(string: plan.originUrl.hasSuffix("/") ? plan.originUrl : "\(plan.originUrl)/") else {
                    await abortForIsolation(webView: webView, reason: "充值入口未通过安全校验，已中止加载。")
                    return
                }
                let html = buildSessionBootstrapHTML(
                    kind: plan.kind,
                    accessToken: plan.accessToken,
                    targetUrl: plan.targetUrl
                )
                webView.loadHTMLString(html, baseURL: baseURL)
            }
        }

        func cleanup(webView: WKWebView) {
            terminated = true
            loadTask?.cancel()
            loadTask = nil
            webView.evaluateJavaScript("try { if (typeof window.__ujsboxAbortBootstrap === 'function') { window.__ujsboxAbortBootstrap(); } sessionStorage.clear(); localStorage.clear(); } catch (_) {}", completionHandler: nil)
            webView.stopLoading()
            webView.navigationDelegate = nil
            let store = webView.configuration.websiteDataStore
            Task { @MainActor in
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
            }
        }

        private func abortForRecreation(webView: WKWebView) async {
            guard !terminated else { return }
            terminated = true
            webView.evaluateJavaScript("try { if (typeof window.__ujsboxAbortBootstrap === 'function') { window.__ujsboxAbortBootstrap(); } } catch (_) {}", completionHandler: nil)
            webView.stopLoading()
            await webView.configuration.websiteDataStore.removeData(
                ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
                modifiedSince: .distantPast
            )
            webView.navigationDelegate = nil
            onRecreationDetected()
        }

        private func abortForIsolation(webView: WKWebView, reason: String) async {
            guard !terminated else { return }
            terminated = true
            webView.stopLoading()
            _ = try? await webView.evaluateJavaScript("try { if (typeof window.__ujsboxAbortBootstrap === 'function') { window.__ujsboxAbortBootstrap(); } sessionStorage.clear(); localStorage.clear(); 'cleared'; } catch (_) { 'failed'; }")
            await webView.configuration.websiteDataStore.removeData(
                ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
                modifiedSince: .distantPast
            )
            webView.navigationDelegate = nil
            onIsolationTerminated(reason)
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction
        ) async -> WKNavigationActionPolicy {
            guard !terminated, isPlanActive(), let url = navigationAction.request.url else {
                return .cancel
            }
            let candidate = url.absoluteString
            if candidate == "about:blank" {
                return .allow
            }
            let isMainFrame = navigationAction.targetFrame?.isMainFrame == true
            let isFromMainFrame = navigationAction.sourceFrame.isMainFrame
            if CardNavigationPolicy.shared.isAllowedWechatPayUrl(url: candidate) {
                let topURL = webView.url?.absoluteString ?? ""
                let trustedTopCashier = CardNavigationPolicy.shared.isAllowedWebUrl(url: topURL)
                    && matchesCardPlanRoute(topURL, viaWebVpn: plan.viaWebVpn)
                guard isMainFrame, isFromMainFrame, trustedTopCashier, !hasHandedToWechat() else {
                    return .cancel
                }
                if navigationAction.navigationType == .linkActivated || navigationAction.navigationType == .formSubmitted {
                    onDirectWechatHandoff(url)
                } else {
                    onRequestWechatConfirmation(url)
                }
                return .cancel
            }
            guard CardNavigationPolicy.shared.isAllowedWebUrl(url: candidate),
                  matchesCardPlanRoute(candidate, viaWebVpn: plan.viaWebVpn) else {
                if plan.viaWebVpn {
                    await abortForIsolation(webView: webView, reason: "WebVPN 模式下检测到跨站或非允许跳转，已终止本次交接并清理会话。")
                } else if isMainFrame {
                    onBlockedChange("已拦截不受信任的外部链接，仅允许学校官方充值与收银台。")
                }
                return .cancel
            }
            if plan.viaWebVpn, !CardNavigationPolicy.shared.isCardOrigin(url: candidate) {
                await abortForIsolation(webView: webView, reason: "WebVPN 下离开一卡通上游无法保证令牌隔离，已终止本次交接并清理会话。")
                return .cancel
            }
            if isMainFrame, let orderId = CardNavigationPolicy.shared.extractCheckoutOrderId(url: candidate) {
                onOrderCaptured(orderId)
            }
            let host = url.host?.lowercased()
            if isMainFrame, (host == "ykt.ujs.edu.cn" || host == "ecardpay.ujs.edu.cn") {
                refererOrigin = "https://\(host!)/"
            }
            if isMainFrame,
               host == "wx.tenpay.com",
               navigationAction.request.value(forHTTPHeaderField: "Referer") != refererOrigin {
                var req = URLRequest(url: url)
                req.setValue(refererOrigin, forHTTPHeaderField: "Referer")
                webView.load(req)
                return .cancel
            }
            onBlockedChange(nil)
            return .allow
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            if isCertificateFailureError(error) {
                Task { @MainActor in
                    await abortForIsolation(webView: webView, reason: "安全证书校验失败，已终止充值会话并清理数据。")
                }
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            if isCertificateFailureError(error) {
                Task { @MainActor in
                    await abortForIsolation(webView: webView, reason: "安全证书校验失败，已终止充值会话并清理数据。")
                }
            }
        }

        func webView(_ webView: WKWebView, didCommit navigation: WKNavigation!) {
            guard !terminated, let committed = webView.url?.absoluteString, !committed.isEmpty, committed != "about:blank" else {
                return
            }
            if !CardNavigationPolicy.shared.isAllowedWebUrl(url: committed)
                || !matchesCardPlanRoute(committed, viaWebVpn: plan.viaWebVpn)
                || (plan.viaWebVpn && !CardNavigationPolicy.shared.isCardOrigin(url: committed)) {
                Task { @MainActor in
                    await abortForIsolation(webView: webView, reason: "检测到不安全的页面跳转，已终止充值会话并清理数据。")
                }
                return
            }
            if let orderId = CardNavigationPolicy.shared.extractCheckoutOrderId(url: committed) {
                onOrderCaptured(orderId)
            }
        }
    }
}

private func buildSessionBootstrapHTML(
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

private func jsonEscapedJSString(_ value: String) -> String {
    guard let data = try? JSONEncoder().encode(value),
          let encoded = String(data: data, encoding: .utf8) else {
        return "\"\""
    }
    return encoded.replacingOccurrences(of: "<", with: "\\u003c")
}

private func cardCookieOriginURL(for cookie: SyncedWebCookie, fallback: URL) -> URL {
    let host = cookie.domain
        .trimmingCharacters(in: CharacterSet(charactersIn: "."))
        .trimmingCharacters(in: .whitespacesAndNewlines)
    guard !host.isEmpty else { return fallback }
    let scheme = cookie.secure ? "https" : "http"
    let rawPath = cookie.path.isEmpty ? "/" : cookie.path
    let path = rawPath.hasPrefix("/") ? rawPath : "/\(rawPath)"
    return URL(string: "\(scheme)://\(host)\(path)") ?? fallback
}

private func formatCardSetCookieHeader(_ cookie: SyncedWebCookie) -> String {
    var parts = ["\(cookie.name)=\(cookie.value)", "Path=\(cookie.path.isEmpty ? "/" : cookie.path)"]
    if cookie.secure { parts.append("Secure") }
    if cookie.httpOnly { parts.append("HttpOnly") }
    return parts.joined(separator: "; ")
}
