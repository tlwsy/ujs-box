import SwiftUI
import UIKit
import WebKit
@preconcurrency import UJSBoxShared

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
                      CardWebPolicy.matchesCardPlanRoute(plan.targetUrl, viaWebVpn: plan.viaWebVpn),
                      CardWebPolicy.matchesCardPlanRoute(plan.originUrl, viaWebVpn: plan.viaWebVpn),
                      let baseURL = URL(string: plan.originUrl.hasSuffix("/") ? plan.originUrl : "\(plan.originUrl)/") else {
                    await abortForIsolation(webView: webView, reason: "充值入口未通过安全校验，已中止加载。")
                    return
                }
                let html = CardWebPolicy.buildSessionBootstrapHTML(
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
                    && CardWebPolicy.matchesCardPlanRoute(topURL, viaWebVpn: plan.viaWebVpn)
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
                  CardWebPolicy.matchesCardPlanRoute(candidate, viaWebVpn: plan.viaWebVpn) else {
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
            if CardWebPolicy.isCertificateFailureError(error) {
                Task { @MainActor in
                    await abortForIsolation(webView: webView, reason: "安全证书校验失败，已终止充值会话并清理数据。")
                }
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            if CardWebPolicy.isCertificateFailureError(error) {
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
                || !CardWebPolicy.matchesCardPlanRoute(committed, viaWebVpn: plan.viaWebVpn)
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
